package com.example.swiftgrab.service

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DownloadServiceHelpersTest {

    @Test
    fun `DownloadErrorSanitizer strips debug noise, chooses last ERROR line, and bounds length`() {
        val raw = """
            [debug] Command-line config: ['--no-playlist']
            [youtube] Extracting URL
            ERROR: First transient warning
            ERROR: [youtube] Private video. Sign in if you've been granted access to this video
        """.trimIndent()

        val cleaned = DownloadErrorSanitizer.sanitize(RuntimeException(raw))
        assertEquals(
            "[youtube] Private video. Sign in if you've been granted access to this video",
            cleaned
        )

        val longError = "ERROR: " + "x".repeat(300)
        val truncated = DownloadErrorSanitizer.sanitize(IllegalStateException(longError))
        assertEquals(240, truncated.length)
        assertTrue(truncated.endsWith("…"))

        assertEquals("IllegalArgumentException", DownloadErrorSanitizer.sanitize(IllegalArgumentException()))
        assertEquals(
            "Download failed",
            DownloadErrorSanitizer.sanitize(RuntimeException("[debug] internal traceback line only"))
        )
        assertEquals(
            "Download failed",
            DownloadErrorSanitizer.sanitize(RuntimeException("[debug] internal details\nERROR:"))
        )
    }

    @Test
    fun `DownloadNotificationManager keeps distinct notification IDs for close task UUID hashes`() {
        val pausedA = DownloadNotificationManager.pausedNotificationId("00000000-0000-4000-8000-000000004301")
        val pausedB = DownloadNotificationManager.pausedNotificationId("00000000-0000-4000-8000-0000000eaa6a")
        assertNotEquals(pausedA, pausedB)
    }

    @Test
    fun `DownloadNotificationManager keeps foreground, paused, and terminal notification IDs disjoint`() {
        val fgId = DownloadNotificationManager.NOTIFICATION_FOREGROUND_ID
        val pausedId = DownloadNotificationManager.pausedNotificationId("task-alpha")
        val terminalId = DownloadNotificationManager.terminalNotificationId("task-alpha")

        assertEquals(1001, fgId)
        assertNotEquals(fgId, pausedId)
        assertNotEquals(fgId, terminalId)
        assertNotEquals(pausedId, terminalId)
    }

    @Test
    fun `DownloadNotificationManager formatBytes formats B, KB, MB, and GB cleanly`() {
        assertEquals("512 B", DownloadNotificationManager.formatBytes(512L))
        assertEquals("2 KB", DownloadNotificationManager.formatBytes(2048L))
        assertEquals("1.5 MB", DownloadNotificationManager.formatBytes(1572864L))
        assertEquals("2.00 GB", DownloadNotificationManager.formatBytes(2L * 1024L * 1024L * 1024L))
    }

    @Test
    fun `DownloadNotificationManager creates valid foreground notification`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val manager = DownloadNotificationManager(context, nm)

        val notification = manager.buildInitialNotification()
        assertTrue((notification.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0)
    }
}
