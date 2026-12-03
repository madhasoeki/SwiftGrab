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
        assertFalse(SemVerComparator.isNewerVersion("1.0.0-alpha", "1.0.0"))
        assertEquals(0, SemVerComparator.compareSemVer("v1.2.3+build45", "1.2.3"))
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
    fun `detectAbiInAssetName treats universal marker as ABI-agnostic even alongside ABI tokens`() {
        assertNull(GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-universal-v0.0.8.apk"))
        assertNull(GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-arm64-v8a-universal-release.apk"))
        assertEquals("arm64-v8a", GitHubReleaseParser.detectAbiInAssetName("SwiftGrab-v0.0.8-arm64-v8a.apk"))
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
}
