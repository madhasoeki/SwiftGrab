package com.example.swiftgrab.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.data.prefs.UserPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class UserPreferencesTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("swiftgrab_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `settings mutations sync reactively across UserPreferences instances`() {
        val prefs1 = UserPreferences(context)
        val prefs2 = UserPreferences(context)

        assertTrue(prefs1.settings.value.instantShareMode)
        assertEquals(DownloadPreset.BEST_VIDEO, prefs1.settings.value.defaultPreset)
        assertFalse(prefs1.settings.value.autoStartClipboard)

        prefs1.setInstantShareMode(false)
        prefs1.setDefaultPreset(DownloadPreset.AUDIO_ONLY)
        prefs1.setAutoStartClipboard(true)

        assertFalse(prefs2.settings.value.instantShareMode)
        assertEquals(DownloadPreset.AUDIO_ONLY, prefs2.settings.value.defaultPreset)
        assertTrue(prefs2.settings.value.autoStartClipboard)
    }

    @Test
    fun `setCustomDownloadLocation and clearCustomDownloadDir update both path and uri atomically`() {
        val prefs = UserPreferences(context)

        assertTrue(
            prefs.setCustomDownloadLocation(
                path = "/storage/emulated/0/Movies/SwiftGrab",
                uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies%2FSwiftGrab"
            )
        )
        assertEquals("/storage/emulated/0/Movies/SwiftGrab", prefs.getCustomDownloadPath())
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3AMovies%2FSwiftGrab",
            prefs.getCustomDownloadUri()
        )
        assertEquals("/storage/emulated/0/Movies/SwiftGrab", prefs.settings.value.customDownloadPath)

        assertTrue(prefs.clearCustomDownloadDir())
        assertNull(prefs.getCustomDownloadPath())
        assertNull(prefs.getCustomDownloadUri())
        assertNull(prefs.settings.value.customDownloadPath)
        assertNull(prefs.settings.value.customDownloadUri)
    }

    @Test
    fun `active apk download metadata persists and clears cleanly`() {
        val prefs = UserPreferences(context)

        assertFalse(prefs.saveActiveApkDownload(-1L, "v0.0.7"))
        assertFalse(prefs.saveActiveApkDownload(10L, " "))

        assertTrue(
            prefs.saveActiveApkDownload(
                downloadId = 42L,
                releaseTag = "v0.0.7",
                checksumsUrl = "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7/checksums.txt",
                apkFileName = "SwiftGrab-v0.0.7-arm64-v8a.apk"
            )
        )
        assertEquals(42L to "v0.0.7", prefs.getActiveApkDownload())
        assertEquals(
            "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7/checksums.txt" to
                "SwiftGrab-v0.0.7-arm64-v8a.apk",
            prefs.getActiveApkVerificationMeta()
        )

        prefs.clearActiveApkDownload()
        assertNull(prefs.getActiveApkDownload())
        assertEquals(null to null, prefs.getActiveApkVerificationMeta())
    }

    @Test
    fun `replaceActiveApkDownload honors superseded guard and clearActiveApkDownloadIfMatches checks ownership`() {
        val prefs1 = UserPreferences(context)
        val prefs2 = UserPreferences(context)

        val (savedFirst, _) = prefs1.replaceActiveApkDownload(
            downloadId = 100L,
            releaseTag = "v0.0.8",
            checksumsUrl = "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.8/checksums.txt",
            apkFileName = "SwiftGrab-v0.0.8-arm64-v8a.apk",
            apkDownloadUrl = "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.8/SwiftGrab-v0.0.8-arm64-v8a.apk",
            expectedSizeBytes = 12_345_678L
        )
        assertTrue(savedFirst)
        assertEquals(12_345_678L, prefs2.getActiveApkDownloadRecord()?.expectedSizeBytes)

        // Superseded request must not overwrite current active record
        val (savedStale, displacedStale) = prefs2.replaceActiveApkDownload(
            downloadId = 99L,
            releaseTag = "v0.0.7",
            checksumsUrl = null,
            apkFileName = "SwiftGrab-v0.0.7.apk",
            apkDownloadUrl = "https://github.com/madhasoeki/SwiftGrab/releases/download/v0.0.7/SwiftGrab-v0.0.7.apk",
            expectedSizeBytes = 1_000L,
            isStillCurrent = { false }
        )
        assertFalse(savedStale)
        assertNull(displacedStale)
        assertEquals(100L to "v0.0.8", prefs1.getActiveApkDownload())

        assertFalse(prefs2.clearActiveApkDownloadIfMatches(99L))
        assertEquals(100L to "v0.0.8", prefs1.getActiveApkDownload())

        assertTrue(prefs2.clearActiveApkDownloadIfMatches(100L))
        assertNull(prefs1.getActiveApkDownload())
    }
}
