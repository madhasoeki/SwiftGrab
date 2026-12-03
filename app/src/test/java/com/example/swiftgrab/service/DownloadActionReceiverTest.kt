package com.example.swiftgrab.service

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DownloadActionReceiverTest {

    @Test
    fun `onReceive dispatches whitelisted action with non-blank taskId`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)
        val receiver = DownloadActionReceiver()

        val intent = Intent(DownloadActionReceiver.ACTION_PAUSE).apply {
            putExtra(DownloadActionReceiver.EXTRA_TASK_ID, "task-42")
        }
        receiver.onReceive(app, intent)

        val started = shadowApp.nextStartedService
        assertEquals(DownloadActionReceiver.ACTION_PAUSE, started?.action)
        assertEquals("task-42", started?.getStringExtra(DownloadActionReceiver.EXTRA_TASK_ID))
    }

    @Test
    fun `onReceive ignores unknown actions or missing taskId`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)
        val receiver = DownloadActionReceiver()

        receiver.onReceive(
            app,
            Intent("com.example.swiftgrab.action.UNSUPPORTED").apply {
                putExtra(DownloadActionReceiver.EXTRA_TASK_ID, "task-1")
            }
        )
        assertNull(shadowApp.nextStartedService)

        receiver.onReceive(
            app,
            Intent(DownloadActionReceiver.ACTION_CANCEL).apply {
                putExtra(DownloadActionReceiver.EXTRA_TASK_ID, "   ")
            }
        )
        assertNull(shadowApp.nextStartedService)

        receiver.onReceive(app, null)
        assertNull(shadowApp.nextStartedService)
    }
}
