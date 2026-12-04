package com.example.swiftgrab.util

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FileSharingHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `isSafeToCopyToShareCache denies app-private directories and system pseudo-filesystems`() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File(app.filesDir, "secret.txt")))
        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File(app.cacheDir, "cached.mp4")))
        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File(app.dataDir, "shared_prefs/prefs.xml")))
        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File("/proc/self/environ")))
        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File("/sys/class/net")))
        assertFalse(FileSharingHelper.isSafeToCopyToShareCache(app, File("/etc/hosts")))

        val externalSample = tempFolder.newFile("shared_clip.mp4")
        assertTrue(FileSharingHelper.isSafeToCopyToShareCache(app, externalSample))
    }

    @Test
    fun `pruneExpiredCacheFiles removes stale cache copies while retaining fresh files`() {
        val cacheDir = tempFolder.newFolder("shared_media")
        val now = 10_000_000_000L
        val expiredFile = File(cacheDir, "old.mp4").apply {
            writeText("old")
            setLastModified(now - (25L * 60L * 60L * 1000L))
        }
        val freshFile = File(cacheDir, "fresh.mp4").apply {
            writeText("fresh")
            setLastModified(now - (2L * 60L * 60L * 1000L))
        }

        FileSharingHelper.pruneExpiredCacheFiles(cacheDir, nowMs = now)

        assertFalse(expiredFile.exists())
        assertTrue(freshFile.exists())
    }

    @Test
    fun `resolveFallbackMimeType maps common video and audio extensions`() {
        assertEquals("video/mp4", FileSharingHelper.resolveFallbackMimeType("mp4"))
        assertEquals("video/x-matroska", FileSharingHelper.resolveFallbackMimeType("MKV"))
        assertEquals("audio/mp4", FileSharingHelper.resolveFallbackMimeType("m4a"))
        assertEquals("audio/opus", FileSharingHelper.resolveFallbackMimeType("opus"))
        assertEquals("*/*", FileSharingHelper.resolveFallbackMimeType("unknownbin"))
    }

    @Test
    fun `prepareShareCacheCopy handles very long source filenames safely under 255-byte limit`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val longName = "a".repeat(230) + ".mp4"
        val longFile = tempFolder.newFile(longName).apply { writeText("video-bytes") }

        val copy = FileSharingHelper.prepareShareCacheCopy(app, longFile)
        assertNotNull("Expected share-cache copy for long filename", copy)
        assertTrue(copy!!.exists())
        assertEquals("video-bytes", copy.readText())
        assertTrue(copy.name.endsWith(".mp4"))
        assertTrue(
            "Filename plus temp UUID suffix must stay <= 255 bytes",
            copy.name.toByteArray(Charsets.UTF_8).size + 41 <= 255
        )

        val restricted = File(app.filesDir, "secret.txt").apply {
            parentFile?.mkdirs()
            writeText("secret")
        }
        assertNull(FileSharingHelper.prepareShareCacheCopy(app, restricted))
    }
}
