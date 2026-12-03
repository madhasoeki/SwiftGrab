package com.example.swiftgrab.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AppUpdateSecurityTest {

    @Test
    fun `SemVerComparator handles Long segments and prerelease precedence accurately`() {
        assertTrue(SemVerComparator.isNewerVersion("v20260901.0.1", "20260900.9.9"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0", "1.0.0-alpha.1"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0-beta", "1.0.0-alpha.9"))
        assertTrue(SemVerComparator.isNewerVersion("1.0.0-alpha.2", "1.0.0-alpha.1"))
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
    fun `parseChecksumForAsset and computeSha256 verify release digests`() {
        val samplePayload = "swiftgrab-release-apk-bytes".toByteArray(Charsets.UTF_8)
        val digest = ApkVerifier.computeSha256(ByteArrayInputStream(samplePayload))
        assertEquals(64, digest.length)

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
}
