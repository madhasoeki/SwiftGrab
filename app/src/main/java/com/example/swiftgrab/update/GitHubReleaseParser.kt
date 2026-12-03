package com.example.swiftgrab.update

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Parser JSON rilis GitHub, pemilih aset APK berbasis ABI perangkat, dan validator URL host resmi.
 */
internal object GitHubReleaseParser {

    val ALLOWED_HTML_HOSTS = setOf("github.com")
    val ALLOWED_ASSET_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )
    val ALLOWED_API_HOSTS = setOf("api.github.com", "github.com")

    private val KNOWN_ABI_MARKERS = listOf(
        "arm64-v8a",
        "armeabi-v7a",
        "x86_64",
        "riscv64",
        "armeabi",
        "mips64",
        "mips",
        "x86"
    )
    private val ABI_MARKER_PATTERNS: Map<String, Regex> = KNOWN_ABI_MARKERS.associateWith { marker ->
        Regex("(^|[-_.])${Regex.escape(marker)}($|[-_.])")
    }
    private val UNIVERSAL_MARKER_PATTERN = Regex("(^|[-_.])universal($|[-_.])")
    private val CHECKSUM_LINE_REGEX = Regex("""^([a-fA-F0-9]{64})\s+\*?(.+)$""")

    fun evaluateReleasePayload(
        jsonBody: String,
        currentVersionName: String,
        supportedAbis: Array<String>
    ): AppUpdateCheckResult {
        val releaseInfo = try {
            parseLatestReleaseInternal(jsonBody, supportedAbis, throwOnInvalidChecksums = true)
        } catch (e: SecurityException) {
            return AppUpdateCheckResult.Error(e.message ?: "Metadata checksum rilis tidak valid.")
        } ?: return AppUpdateCheckResult.UpToDate(SemVerComparator.normalizeVersion(currentVersionName))

        if (SemVerComparator.parseSemVerOrNull(releaseInfo.tagName) == null) {
            return AppUpdateCheckResult.Error("Format versi rilis tidak valid (${releaseInfo.tagName}).")
        }

        return if (SemVerComparator.isNewerVersion(releaseInfo.tagName, currentVersionName)) {
            AppUpdateCheckResult.UpdateAvailable(releaseInfo)
        } else {
            AppUpdateCheckResult.UpToDate(SemVerComparator.normalizeVersion(currentVersionName))
        }
    }

    fun parseLatestRelease(
        jsonBody: String,
        supportedAbis: Array<String> = emptyArray()
    ): AppUpdateInfo? =
        parseLatestReleaseInternal(jsonBody, supportedAbis, throwOnInvalidChecksums = false)

    private fun parseLatestReleaseInternal(
        jsonBody: String,
        supportedAbis: Array<String>,
        throwOnInvalidChecksums: Boolean
    ): AppUpdateInfo? {
        val json = JSONObject(jsonBody)
        if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
            return null
        }

        val rawTag = json.optString("tag_name", "").trim()
        if (rawTag.isEmpty()) return null

        val normalizedVersion = SemVerComparator.normalizeVersion(rawTag)
        val rawBody = json.optString("body", "").trim()
        val changelog = rawBody.ifBlank { "Perbaikan bug dan peningkatan performa." }

        val rawHtmlUrl = json.optString("html_url", "").trim()
        val htmlUrl = if (isAllowedGitHubHttpsUrl(rawHtmlUrl, ALLOWED_HTML_HOSTS)) {
            rawHtmlUrl
        } else {
            AppUpdateManager.GITHUB_RELEASES_PAGE_URL
        }

        val apkAssets = mutableListOf<ReleaseAsset>()
        var checksumsUrl: String? = null
        val assetsArray = json.optJSONArray("assets")
        if (assetsArray != null) {
            for (i in 0 until assetsArray.length()) {
                val assetObj = assetsArray.optJSONObject(i) ?: continue
                val assetName = assetObj.optString("name", "").trim()
                val downloadUrl = assetObj.optString("browser_download_url", "").trim()
                val sizeBytes = assetObj.optLong("size", 0L)

                if (assetName.equals("checksums.txt", ignoreCase = true)) {
                    if (!isAllowedGitHubHttpsUrl(downloadUrl, ALLOWED_ASSET_HOSTS)) {
                        if (throwOnInvalidChecksums) {
                            throw SecurityException("URL checksums.txt rilis tidak valid atau tidak berasal dari host tepercaya.")
                        }
                        continue
                    }
                    checksumsUrl = downloadUrl
                    continue
                }

                if (!isAllowedGitHubHttpsUrl(downloadUrl, ALLOWED_ASSET_HOSTS)) continue

                if (isApkUrl(downloadUrl, assetName)) {
                    val resolvedName = assetName.ifBlank {
                        downloadUrl.substringBefore('?').substringAfterLast('/', "SwiftGrab-$rawTag.apk")
                    }
                    apkAssets.add(
                        ReleaseAsset(
                            name = resolvedName,
                            downloadUrl = downloadUrl,
                            sizeBytes = sizeBytes
                        )
                    )
                }
            }
        }

        val bestAsset = selectBestApkAsset(apkAssets, supportedAbis)

        return AppUpdateInfo(
            versionName = normalizedVersion,
            tagName = rawTag,
            changelog = changelog,
            htmlUrl = htmlUrl,
            apkDownloadUrl = bestAsset?.downloadUrl,
            apkFileName = bestAsset?.name,
            apkSizeBytes = bestAsset?.sizeBytes ?: 0L,
            checksumsUrl = checksumsUrl
        )
    }

    fun selectBestApkAsset(
        assets: List<ReleaseAsset>,
        supportedAbis: Array<String>
    ): ReleaseAsset? {
        if (assets.isEmpty()) return null

        for (abi in supportedAbis) {
            val cleanAbi = abi.trim().lowercase(Locale.US)
            if (cleanAbi.isEmpty()) continue
            val matched = assets.firstOrNull { asset ->
                detectAbiInAssetName(asset.name) == cleanAbi
            }
            if (matched != null) return matched
        }

        val universal = assets.firstOrNull { asset ->
            isUniversalAssetName(asset.name)
        }
        if (universal != null) return universal

        return assets.firstOrNull { asset ->
            detectAbiInAssetName(asset.name) == null
        }
    }

    private fun isUniversalAssetName(fileName: String): Boolean {
        val stem = fileName.substringBeforeLast('.', fileName).lowercase(Locale.US)
        return UNIVERSAL_MARKER_PATTERN.containsMatchIn(stem)
    }

    fun detectAbiInAssetName(fileName: String): String? {
        if (isUniversalAssetName(fileName)) {
            return null
        }
        val stem = fileName.substringBeforeLast('.', fileName).lowercase(Locale.US)
        return KNOWN_ABI_MARKERS.firstOrNull { marker ->
            ABI_MARKER_PATTERNS[marker]?.containsMatchIn(stem) == true
        }
    }

    fun isAllowedGitHubHttpsUrl(url: String?, allowedHosts: Set<String> = ALLOWED_ASSET_HOSTS): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        if (trimmed.any { it <= ' ' || it.code == 0x7F }) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
            scheme == "https" && uri.userInfo == null && host in allowedHosts
        } catch (_: Exception) {
            false
        }
    }

    fun isAllowedEndpointUrl(endpointUrl: String): Boolean {
        return try {
            val uri = URI(endpointUrl.trim())
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host?.lowercase(Locale.US) ?: return false
            if (uri.userInfo != null) return false
            when {
                scheme == "https" && host in ALLOWED_API_HOSTS -> true
                (scheme == "http" || scheme == "https") && (host == "127.0.0.1" || host == "localhost") -> true
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isApkUrl(url: String, name: String): Boolean {
        val cleanUrl = url.substringBefore('?')
        return cleanUrl.endsWith(".apk", ignoreCase = true) ||
            name.endsWith(".apk", ignoreCase = true)
    }

    fun sanitizeApkFileName(rawName: String?, tagName: String): String {
        val fallback = "SwiftGrab-${SemVerComparator.normalizeVersion(tagName).ifBlank { "latest" }}.apk"
        val candidate = rawName?.trim()?.takeIf { it.isNotBlank() } ?: fallback
        val baseName = candidate.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .ifBlank { fallback }
        return if (baseName.endsWith(".apk", ignoreCase = true)) baseName else "$baseName.apk"
    }

    fun parseChecksumForAsset(checksumsContent: String, assetFileName: String): String? {
        val targetName = assetFileName.substringAfterLast('/').trim()
        if (targetName.isEmpty()) return null
        for (line in checksumsContent.lineSequence()) {
            val match = CHECKSUM_LINE_REGEX.matchEntire(line.trim()) ?: continue
            val sha = match.groupValues[1]
            val file = match.groupValues[2].trim().substringAfterLast('/')
            if (file.equals(targetName, ignoreCase = true)) {
                return sha.lowercase(Locale.US)
            }
        }
        return null
    }
}
