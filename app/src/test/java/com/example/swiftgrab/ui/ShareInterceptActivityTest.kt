package com.example.swiftgrab.ui

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ShareInterceptActivityTest {

    @Test
    fun `sending local file URI or non-URL text finishes immediately without starting DownloadForegroundService`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)

        val localUriIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "file:///etc/passwd")
        }
        val controller1 = Robolectric.buildActivity(ShareInterceptActivity::class.java, localUriIntent).setup()
        assertTrue(controller1.get().isFinishing)
        assertNull(shadowApp.nextStartedService)

        val contentUriIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "content://com.example.swiftgrab.fileprovider/apks/test.apk")
        }
        val controller2 = Robolectric.buildActivity(ShareInterceptActivity::class.java, contentUriIntent).setup()
        assertTrue(controller2.get().isFinishing)
        assertNull(shadowApp.nextStartedService)

        val plainTextIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "hello world not a url")
        }
        val controller3 = Robolectric.buildActivity(ShareInterceptActivity::class.java, plainTextIntent).setup()
        assertTrue(controller3.get().isFinishing)
        assertNull(shadowApp.nextStartedService)
    }
}
