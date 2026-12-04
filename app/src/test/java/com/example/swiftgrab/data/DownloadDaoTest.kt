package com.example.swiftgrab.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.swiftgrab.data.db.AppDatabase
import com.example.swiftgrab.data.db.DownloadDao
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DownloadDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: DownloadDao

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadDao()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `markCompleted does not overwrite canceled task`() = runTest {
        val canceled = DownloadTaskEntity(
            id = "task-canceled",
            url = "https://youtube.com/watch?v=c1",
            title = "Canceled Video",
            status = DownloadStatus.CANCELED
        )
        dao.upsertTask(canceled)

        dao.markCompleted(
            id = "task-canceled",
            outputPath = "/sdcard/Download/SwiftGrab/c1.mp4",
            totalBytes = 1024L
        )

        val stored = dao.getTaskById("task-canceled")
        assertNotNull(stored)
        assertEquals(DownloadStatus.CANCELED, stored!!.status)
        assertNull(stored.outputPath)
    }

    @Test
    fun `reconcileDownloadingTasksNotIn pauses only orphaned downloading tasks`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "active-1",
                url = "https://youtube.com/watch?v=1",
                title = "Active",
                status = DownloadStatus.DOWNLOADING
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "orphan-1",
                url = "https://youtube.com/watch?v=2",
                title = "Orphan",
                status = DownloadStatus.DOWNLOADING,
                speed = "2.0 MB/s",
                eta = "00:12"
            )
        )

        val changed = dao.reconcileDownloadingTasksNotIn(activeTaskIds = setOf("active-1"))
        assertEquals(1, changed)
        assertEquals(DownloadStatus.DOWNLOADING, dao.getTaskById("active-1")?.status)

        val orphan = dao.getTaskById("orphan-1")!!
        assertEquals(DownloadStatus.PAUSED, orphan.status)
        assertEquals("", orphan.speed)
        assertEquals("", orphan.eta)
    }

    @Test
    fun `flushProgressAndReconcileToPaused saves latest progress before pausing`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "flush-1",
                url = "https://youtube.com/watch?v=f1",
                title = "Flushable",
                status = DownloadStatus.DOWNLOADING,
                progress = 10f,
                downloadedBytes = 100L,
                totalBytes = 1000L
            )
        )

        val updated = dao.flushProgressAndReconcileToPaused(
            id = "flush-1",
            progress = 72.5f,
            downloadedBytes = 725L,
            totalBytes = 1000L
        )

        assertEquals(1, updated)
        val stored = dao.getTaskById("flush-1")!!
        assertEquals(DownloadStatus.PAUSED, stored.status)
        assertEquals(72.5f, stored.progress, 0.01f)
        assertEquals(725L, stored.downloadedBytes)
    }

    @Test
    fun `upsertTask and deleteCompletedTasks manage lifecycle accurately`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "done-1",
                url = "https://youtube.com/watch?v=d1",
                title = "Done",
                status = DownloadStatus.COMPLETED,
                presetName = "HIGH_QUALITY_1080P"
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "queued-1",
                url = "https://youtube.com/watch?v=q1",
                title = "Queued",
                status = DownloadStatus.QUEUED
            )
        )

        dao.deleteCompletedTasks()
        val remaining = dao.observeAllTasks().first()
        assertEquals(listOf("queued-1"), remaining.map { it.id })
    }

    @Test
    fun `claimQueuedTask atomically transitions QUEUED to DOWNLOADING and rejects non-queued states`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "claim-queued",
                url = "https://youtube.com/watch?v=q2",
                title = "Queued Task",
                status = DownloadStatus.QUEUED
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "claim-paused",
                url = "https://youtube.com/watch?v=p2",
                title = "Paused Task",
                status = DownloadStatus.PAUSED
            )
        )

        assertEquals(1, dao.claimQueuedTask("claim-queued"))
        assertEquals(DownloadStatus.DOWNLOADING, dao.getTaskById("claim-queued")?.status)
        // Second claim on the same now-DOWNLOADING task must affect 0 rows
        assertEquals(0, dao.claimQueuedTask("claim-queued"))
        assertEquals(0, dao.claimQueuedTask("claim-paused"))
    }

    @Test
    fun `pauseIfActive pauses active tasks and never overwrites COMPLETED`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "active-task",
                url = "https://youtube.com/watch?v=a1",
                title = "Active",
                status = DownloadStatus.DOWNLOADING
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "completed-task",
                url = "https://youtube.com/watch?v=c2",
                title = "Completed",
                status = DownloadStatus.COMPLETED,
                outputPath = "/sdcard/Download/SwiftGrab/c2.mp4"
            )
        )

        assertEquals(1, dao.pauseIfActive("active-task", progress = 55f, downloadedBytes = 550L, totalBytes = 1000L))
        val paused = dao.getTaskById("active-task")!!
        assertEquals(DownloadStatus.PAUSED, paused.status)
        assertEquals(55f, paused.progress, 0.01f)
        assertEquals(550L, paused.downloadedBytes)
        assertEquals(1000L, paused.totalBytes)
        assertEquals("", paused.speed)
        assertEquals("", paused.eta)
        assertEquals(0, dao.pauseIfActive("completed-task"))
        assertEquals(DownloadStatus.COMPLETED, dao.getTaskById("completed-task")?.status)
    }

    @Test
    fun `cancelIfNotCompleted cancels active tasks and never overwrites COMPLETED`() = runTest {
        dao.upsertTask(
            DownloadTaskEntity(
                id = "cancel-active",
                url = "https://youtube.com/watch?v=c10",
                title = "Downloading",
                status = DownloadStatus.DOWNLOADING,
                speed = "1.2 MB/s",
                eta = "00:15"
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "cancel-done",
                url = "https://youtube.com/watch?v=c11",
                title = "Done",
                status = DownloadStatus.COMPLETED,
                outputPath = "/sdcard/Download/SwiftGrab/c11.mp4"
            )
        )

        assertEquals(1, dao.cancelIfNotCompleted("cancel-active"))
        val canceled = dao.getTaskById("cancel-active")!!
        assertEquals(DownloadStatus.CANCELED, canceled.status)
        assertEquals("", canceled.speed)
        assertEquals("", canceled.eta)

        assertEquals(0, dao.cancelIfNotCompleted("cancel-done"))
        assertEquals(DownloadStatus.COMPLETED, dao.getTaskById("cancel-done")?.status)
    }
}
