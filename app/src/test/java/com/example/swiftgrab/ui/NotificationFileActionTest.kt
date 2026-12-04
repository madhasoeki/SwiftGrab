package com.example.swiftgrab.ui

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NotificationFileActionTest {

    @Test
    fun `isSupportedAction accepts only OPEN_FILE and SHARE_FILE`() {
        assertTrue(NotificationFileActionActivity.isSupportedAction(NotificationFileActionActivity.ACTION_OPEN_FILE))
        assertTrue(NotificationFileActionActivity.isSupportedAction(NotificationFileActionActivity.ACTION_SHARE_FILE))
        assertFalse(NotificationFileActionActivity.isSupportedAction("com.example.UNKNOWN"))
        assertFalse(NotificationFileActionActivity.isSupportedAction(null))
    }

    @Test
    fun `missing file path or unsupported action finishes activity safely`() {
        val missingPathIntent = Intent(NotificationFileActionActivity.ACTION_OPEN_FILE)
        val controller1 = Robolectric.buildActivity(NotificationFileActionActivity::class.java, missingPathIntent).setup()
        assertTrue(controller1.get().isFinishing)

        val unsupportedIntent = Intent("com.example.INVALID").apply {
            putExtra(NotificationFileActionActivity.EXTRA_FILE_PATH, "/sdcard/Download/SwiftGrab/video.mp4")
        }
        val controller2 = Robolectric.buildActivity(NotificationFileActionActivity::class.java, unsupportedIntent).setup()
        assertTrue(controller2.get().isFinishing)
    }
}
