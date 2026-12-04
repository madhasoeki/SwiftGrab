package com.example.swiftgrab.update

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AppUpdateSecurityTest {

    @Test
    fun `SemVerComparator handles Long segments and prerelease precedence accurately`() {
        assertTrue(SemVerComparator.isNewerVersion("v20260901.0.1", "20260900.9.9"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0", "1.0.0-alpha.1"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0-beta", "1.0.0-alpha.9"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0-alpha.2", "1.0.0-alpha.1"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.1.hotfix", "1.0.0"))
        assertTrue(SemVerComparator.isNewerVersion("1.2.3--1", "1.2.3-0"))
        assertFalse(SemVerComparator.isNewerVersion("v0.0.7-rc..1", "0.0.6"))
        assertNull(SemVerComparator.parseSemVerOrNull("v0.0.7-rc..1"))
        assertFalse(SemVerComparator.isNewerVersion("1.0.0-alpha", "1.0.0"))
        assertEquals(0, SemVerComparator.compareSemVer("v1.2.3+build45", "1.2.3"))
    }

    @Test
    fun `evaluateReleasePayload reports Error for unparseable version tags or untrusted checksums URL`() {
        val unparseableTagPayload = """{"tag_name":"latest","draft":false,"prerelease":false,"assets":[]}"""
        val invalidVersionResult = GitHubReleaseParser.evaluateReleasePayload(
            jsonBody = unparseableTagPayload,
            currentVersionName = "0.0.6",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertTrue(invalidVersionResult is AppUpdateCheckResult.Error)

        val badChecksumsPayload = """
            {
              "tag_name": "v0.0.7",
              "html_url": "https://github.com/madhasoeki/SwiftGrab/releases/tag/v0.0.7",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://evil.example/checksums.txt"
                },
                {
                  "name": "SwiftGrab-v0.0.7-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7/SwiftGrab-v0.0.7-arm64-v8a.apk"
                }
              ]
            }
        """.trimIndent()
        val badChecksumResult = GitHubReleaseParser.evaluateReleasePayload(
            jsonBody = badChecksumsPayload,
            currentVersionName = "0.0.6",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertTrue(badChecksumResult is AppUpdateCheckResult.Error)

        // When already on 0.0.7, untrusted checksum metadata on v0.0.7 should still report UpToDate
        val sameVersionBadChecksum = GitHubReleaseParser.evaluateReleasePayload(
            jsonBody = badChecksumsPayload,
            currentVersionName = "0.0.7",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertTrue(sameVersionBadChecksum is AppUpdateCheckResult.UpToDate)
    }

    @Test
    fun `GitHubReleaseParser rejects non-HTTPS, userinfo, untrusted hosts, and control whitespace`() {
        assertTrue(
            GitHubReleaseParser.isAllowedGitHubHttpsUrl(
                "https://objects.githubusercontent.com/swiftgrab/app-arm64-v8a-release.apk"
            )
        )
        assertTrue(
            GitHubReleaseParser.isAllowedGitHubHttpsUrl(
                "https://release-assets.githubusercontent.com/releases/123/SwiftGrab.apk"
            )
        )
        assertFalse(GitHubReleaseParser.isAllowedGitHubHttpsUrl("http://github.com/madhasoeki/SwiftGrab/releases"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubHttpsUrl("https://evil.example/SwiftGrab.apk"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubHttpsUrl("https://user:pass@github.com/SwiftGrab.apk"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubHttpsUrl("https://github.com/SwiftGrab\n.apk"))
    }

    @Test
    fun `detectAbiInAssetName and selectBestApkAsset require delimited universal marker`() {
        assertNull(GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-universal-v0.0.8.apk"))
        assertNull(GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-arm64-v8a-universal-release.apk"))
        assertEquals("arm64-v8a", GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-v0.0.8-arm64-v8a.apk"))

        val nonUniversalX86 = ReleaseAsset("SwiftGrab-nonuniversal-x86.apk", "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.8/nonuniversal.apk")
        assertNull(GitHubReleaseParser.selectBestApkAsset(listOf(nonUniversalX86), arrayOf("arm64-v8a")))

        // Release tag containing "universal" must not hijack ABI selection for split APKs
        val tagWithUniversalAssets = listOf(
            ReleaseAsset("SwiftGrab-v0.0.7-universal-x86_64.apk", "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7-universal/x86_64.apk"),
            ReleaseAsset("SwiftGrab-v0.0.7-universal-arm64-v8a.apk", "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7-universal/arm64.apk")
        )
        val pickedArm64 = GitHubReleaseParser.selectBestApkAsset(
            tagWithUniversalAssets,
            arrayOf("arm64-v8a"),
            releaseTag = "v0.0.7-universal"
        )
        assertEquals("SwiftGrab-v0.0.7-universal-arm64-v8a.apk", pickedArm64?.name)
        assertNull(GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-v0.0.7-universal.apk", releaseTag = "v0.0.7-universal"))
    }

    @Test
    fun `parseChecksumForAsset and computeSha256 match known SHA-256 vector`() {
        val samplePayload = "abc".toByteArray(Charsets.UTF_8)
        val expectedAbcDigest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val digest = ApkVerifier.computeSha256(ByteArrayInputStream(samplePayload))
        assertEquals(expectedAbcDigest, digest)

        val manifest = """
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  release-assets/SwiftGrab-v0.0.7-armeabi-v7a.apk
            $digest *release-assets/SwiftGrab-v0.0.7-arm64-v8a.apk
        """.trimIndent()

        assertEquals(
            digest,
            GitHubReleaseParser.parseChecksumForAsset(manifest, "SwiftGrab-v0.0.7-arm64-v8a.apk")
        )
        assertNull(GitHubReleaseParser.parseChecksumForAsset(manifest, "SwiftGrab-v0.0.7-x86_64.apk"))
    }

    @Test
    fun `verifyDownloadedApk fails cleanly on invalid archive or missing file`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val tempFile = File.createTempFile("bad_update_", ".apk", context.cacheDir).apply {
            writeText("not-a-valid-apk-archive")
        }
        try {
            val result = ApkVerifier.verifyDownloadedApk(context, tempFile, expectedSha256 = null)
            assertTrue(result.isFailure)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `sweepStaleStagingFiles removes expired tmp and inactive apk files while preserving active staging`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val verifiedDir = File(context.cacheDir, "verified_apks").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val now = 10_000_000_000L
        val staleTmp = File(verifiedDir, "update_100_abc.tmp").apply {
            writeText("stale-tmp")
            setLastModified(now - (2L * 60L * 60L * 1000L))
        }
        val freshTmp = File(verifiedDir, "update_200_def.tmp").apply {
            writeText("fresh-tmp")
            setLastModified(now - (5L * 60L * 1000L))
        }
        val oldApk = File(verifiedDir, "update_100.apk").apply { writeText("old-apk") }
        val activeApk = File(verifiedDir, "update_200.apk").apply { writeText("active-apk") }

        try {
            AppUpdateManager.sweepStaleStagingFiles(context, activeId = 200L, nowMs = now)
            assertFalse(staleTmp.exists())
            assertFalse(oldApk.exists())
            assertTrue(freshTmp.exists())
            assertTrue(activeApk.exists())

            AppUpdateManager.sweepStaleStagingFiles(context, activeId = null, nowMs = now)
            assertFalse(activeApk.exists())
            assertTrue(freshTmp.exists())
        } finally {
            verifiedDir.deleteRecursively()
        }
    }
}
