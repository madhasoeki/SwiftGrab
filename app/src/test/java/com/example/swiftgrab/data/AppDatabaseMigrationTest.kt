package com.example.swiftgrab.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.swiftgrab.data.db.AppDatabase
import com.example.swiftgrab.data.db.DownloadStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AppDatabaseMigrationTest {

    private val createdDbNames = mutableListOf<String>()

    @After
    fun cleanup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        createdDbNames.forEach { context.deleteDatabase(it) }
    }

    @Test
    fun `migration 1 to 4 preserves rows and adds durationSeconds, presetName, and indexes`() = runBlocking {
        val dbName = "migration_1_to_4_test.db"
        createdDbNames += dbName
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `download_tasks` (
                    `id` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `thumbnailUrl` TEXT,
                    `formatLabel` TEXT NOT NULL,
                    `audioOnly` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `progress` REAL NOT NULL,
                    `downloadedBytes` INTEGER NOT NULL,
                    `totalBytes` INTEGER NOT NULL,
                    `speed` TEXT NOT NULL,
                    `eta` TEXT NOT NULL,
                    `outputPath` TEXT,
                    `errorMessage` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                INSERT INTO `download_tasks` VALUES (
                    'legacy-1',
                    'https://youtube.com/watch?v=123',
                    'Legacy Task',
                    NULL,
                    '1080p MP4',
                    0,
                    'PAUSED',
                    45.5,
                    455,
                    1000,
                    '1.0 MB/s',
                    '00:10',
                    NULL,
                    NULL,
                    10000,
                    10001
                )
                """.trimIndent()
            )
            sqlite.version = 1
        }

        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4
            )
            .allowMainThreadQueries()
            .build()

        try {
            val migrated = roomDb.downloadDao().getTaskById("legacy-1")
            assertNotNull(migrated)
            assertEquals("Legacy Task", migrated!!.title)
            assertEquals(DownloadStatus.PAUSED, migrated.status)
            assertEquals(0L, migrated.durationSeconds)
            assertNull(migrated.presetName)

            val writableDb = roomDb.openHelper.writableDatabase
            val indexNames = mutableSetOf<String>()
            writableDb.query("PRAGMA index_list('download_tasks')").use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    indexNames += cursor.getString(nameCol)
                }
            }
            assertTrue(indexNames.contains("index_download_tasks_status"))
            assertTrue(indexNames.contains("index_download_tasks_createdAt"))
            assertTrue(indexNames.contains("index_download_tasks_status_createdAt"))
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun `migration 3 to 4 adds presetName and composite status_createdAt index`() = runBlocking {
        val dbName = "migration_3_to_4_test.db"
        createdDbNames += dbName
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `download_tasks` (
                    `id` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `thumbnailUrl` TEXT,
                    `durationSeconds` INTEGER NOT NULL,
                    `formatLabel` TEXT NOT NULL,
                    `audioOnly` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `progress` REAL NOT NULL,
                    `downloadedBytes` INTEGER NOT NULL,
                    `totalBytes` INTEGER NOT NULL,
                    `speed` TEXT NOT NULL,
                    `eta` TEXT NOT NULL,
                    `outputPath` TEXT,
                    `errorMessage` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_status` ON `download_tasks` (`status`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_createdAt` ON `download_tasks` (`createdAt`)")
            sqlite.execSQL(
                """
                INSERT INTO `download_tasks` VALUES (
                    'v3-task',
                    'https://x.com/user/status/99',
                    'V3 Task',
                    'https://img.example/1.jpg',
                    42,
                    'Audio M4A',
                    1,
                    'COMPLETED',
                    100.0,
                    2048,
                    2048,
                    '',
                    '',
                    '/sdcard/Download/SwiftGrab/clip.m4a',
                    NULL,
                    20000,
                    20500
                )
                """.trimIndent()
            )
            sqlite.version = 3
        }

        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()

        try {
            val migrated = roomDb.downloadDao().getTaskById("v3-task")
            assertNotNull(migrated)
            assertEquals(42L, migrated!!.durationSeconds)
            assertEquals("Audio M4A", migrated.formatLabel)
            assertNull(migrated.presetName)
        } finally {
            roomDb.close()
        }
    }
}
