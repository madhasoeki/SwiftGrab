package com.example.swiftgrab.util

import android.app.Application
import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class StorageHelperSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolvePathFromDocumentId handles primary slice accurately and rejects path traversal`() {
        val primaryRoot = tempFolder.newFolder("primary")
        val externalRoot = tempFolder.newFolder("1A2B-3C4D")

        assertEquals(
            File(primaryRoot, "Movies/SwiftGrab").absolutePath,
            StorageHelper.resolvePathFromDocumentId(
                docId = "PRIMARY:Movies/SwiftGrab",
                primaryStorageRoot = primaryRoot,
                externalStorageDirs = listOf(externalRoot)
            )
        )

        assertNull(
            StorageHelper.resolvePathFromDocumentId(
                docId = "primary:../../etc/passwd",
                primaryStorageRoot = primaryRoot,
                externalStorageDirs = listOf(externalRoot)
            )
        )
        assertNull(
            StorageHelper.resolvePathFromDocumentId(
                docId = "../evil:Movies",
                primaryStorageRoot = primaryRoot,
                externalStorageDirs = listOf(externalRoot)
            )
        )
    }

    @Test
    fun `getDisplayLabelFromTreeUri handles external and non-external SAF providers cleanly`() {
        val nonExternalUri = "content://com.android.providers.downloads.documents/tree/downloads".toUri()
        assertEquals("downloads", StorageHelper.getDisplayLabelFromTreeUri(nonExternalUri))

        val primaryUri = "content://com.android.externalstorage.documents/tree/primary%3AMovies%2FSwiftGrab".toUri()
        assertEquals("Penyimpanan Utama / Movies/SwiftGrab", StorageHelper.getDisplayLabelFromTreeUri(primaryUri))
    }
}
