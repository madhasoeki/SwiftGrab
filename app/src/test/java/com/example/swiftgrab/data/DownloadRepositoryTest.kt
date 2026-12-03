package com.example.swiftgrab.data

import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.repository.DownloadRepository
import com.example.swiftgrab.data.repository.LiveProgress
import com.example.swiftgrab.fakes.FakeDownloadDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadRepositoryTest {

    @Test
    fun `observeTasksByStatusesAsc returns tasks sorted by createdAt ascending`() = runTest {
        val repo = DownloadRepository(FakeDownloadDao())

        val task1 = DownloadTaskEntity(id = "task-1", url = "https://example.com/1", title = "First", createdAt = 1000L, status = DownloadStatus.QUEUED)
        val task2 = DownloadTaskEntity(id = "task-2", url = "https://example.com/2", title = "Second", createdAt = 2000L, status = DownloadStatus.QUEUED)
        repo.upsertTask(task1)
        repo.upsertTask(task2)

        val queuedAsc = repo.observeTasksByStatusesAsc(listOf(DownloadStatus.QUEUED)).first()
        assertEquals(2, queuedAsc.size)
        assertEquals("task-1", queuedAsc[0].id)
        assertEquals("task-2", queuedAsc[1].id)

        val queuedDesc = repo.observeTasksByStatuses(listOf(DownloadStatus.QUEUED)).first()
        assertEquals("task-2", queuedDesc[0].id)
        assertEquals("task-1", queuedDesc[1].id)
    }

    @Test
    fun `createTask inserts queued task and updates progress and completion`() = runTest {
        val repo = DownloadRepository(FakeDownloadDao())

        val task = repo.createTask(
            id = "task-1",
            url = "https://example.com/video",
            title = "Sample Video",
            formatLabel = "MP4 1080p",
            audioOnly = false
        )

        assertEquals(DownloadStatus.QUEUED, task.status)
        assertEquals(1, repo.allTasks.first().size)

        repo.updateStatus("task-1", DownloadStatus.DOWNLOADING)
        repo.updateProgress(
            id = "task-1",
            progress = 55.5f,
            downloadedBytes = 555_000L,
            totalBytes = 1_000_000L,
            speed = "8.4 MB/s",
            eta = "00:09"
        )

        val inProgress = repo.getTask("task-1")
        assertNotNull(inProgress)
        assertEquals(DownloadStatus.DOWNLOADING, inProgress?.status)
        assertEquals(55.5f, inProgress?.progress)
        assertEquals("8.4 MB/s", inProgress?.speed)

        repo.markCompleted("task-1", "/storage/emulated/0/Download/video.mp4", 1_000_000L)
        val completed = repo.getTask("task-1")
        assertEquals(DownloadStatus.COMPLETED, completed?.status)
        assertEquals(100f, completed?.progress)
        assertEquals("/storage/emulated/0/Download/video.mp4", completed?.outputPath)

        repo.deleteCompletedTasks()
        assertNull(repo.getTask("task-1"))
    }

    @Test
    fun `reconcileInterruptedDownloads converts stuck DOWNLOADING tasks to PAUSED while preserving progress`() = runTest {
        val dao = FakeDownloadDao()
        val repo = DownloadRepository(dao)

        dao.upsertTask(
            DownloadTaskEntity(
                id = "stuck-1",
                url = "https://example.com/1",
                title = "Video 1",
                status = DownloadStatus.DOWNLOADING,
                progress = 42.5f,
                downloadedBytes = 425_000L,
                totalBytes = 1_000_000L,
                speed = "3.2 MB/s",
                eta = "00:12"
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "queued-1",
                url = "https://example.com/2",
                title = "Video 2",
                status = DownloadStatus.QUEUED
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "completed-1",
                url = "https://example.com/3",
                title = "Video 3",
                status = DownloadStatus.COMPLETED,
                progress = 100f
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "failed-1",
                url = "https://example.com/4",
                title = "Video 4",
                status = DownloadStatus.FAILED,
                errorMessage = "Network error"
            )
        )

        val recovered = repo.reconcileInterruptedDownloads()
        assertEquals(1, recovered)

        val stuck = repo.getTask("stuck-1")
        assertEquals(DownloadStatus.PAUSED, stuck?.status)
        assertEquals(42.5f, stuck?.progress)
        assertEquals(425_000L, stuck?.downloadedBytes)
        assertEquals(1_000_000L, stuck?.totalBytes)
        assertEquals("", stuck?.speed)
        assertEquals("", stuck?.eta)
        assertNull(stuck?.errorMessage)

        assertEquals(DownloadStatus.QUEUED, repo.getTask("queued-1")?.status)
        assertEquals(DownloadStatus.COMPLETED, repo.getTask("completed-1")?.status)
        assertEquals(DownloadStatus.FAILED, repo.getTask("failed-1")?.status)
        assertEquals("Network error", repo.getTask("failed-1")?.errorMessage)
    }

    @Test
    fun `reconcileInterruptedDownloads excludes active task ids and leaves non-downloading tasks untouched`() = runTest {
        val dao = FakeDownloadDao()
        val repo = DownloadRepository(dao)

        dao.upsertTask(
            DownloadTaskEntity(
                id = "active-1",
                url = "https://example.com/active",
                title = "Active",
                status = DownloadStatus.DOWNLOADING,
                progress = 60f,
                speed = "5.0 MB/s",
                eta = "00:05"
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "orphaned-1",
                url = "https://example.com/orphaned",
                title = "Orphaned",
                status = DownloadStatus.DOWNLOADING,
                progress = 20f,
                speed = "1.0 MB/s",
                eta = "00:40"
            )
        )

        val recovered = repo.reconcileInterruptedDownloads(activeTaskIds = setOf("active-1"))
        assertEquals(1, recovered)

        val active = repo.getTask("active-1")
        assertEquals(DownloadStatus.DOWNLOADING, active?.status)
        assertEquals("5.0 MB/s", active?.speed)

        val orphaned = repo.getTask("orphaned-1")
        assertEquals(DownloadStatus.PAUSED, orphaned?.status)
        assertEquals(20f, orphaned?.progress)
        assertEquals("", orphaned?.speed)
        assertEquals("", orphaned?.eta)

        // Calling reconcileInterruptedDownload on a non-DOWNLOADING task must be a no-op
        assertEquals(0, repo.reconcileInterruptedDownload("orphaned-1"))
    }

    @Test
    fun `updateMetadata updates thumbnail and duration and preserves them when fallback update passes null`() = runTest {
        val repo = DownloadRepository(FakeDownloadDao())

        val created = repo.createTask(
            id = "meta-1",
            url = "https://example.com/watch?v=1",
            formatLabel = "MP4 1080p"
        )
        assertNull(created.thumbnailUrl)
        assertEquals(0L, created.durationSeconds)

        repo.updateMetadata(
            id = "meta-1",
            title = "Real Video Title",
            thumbnailUrl = "https://cdn.example.com/thumb.jpg",
            durationSeconds = 245L,
            formatLabel = "MP4 1080p"
        )

        val enriched = repo.getTask("meta-1")
        assertEquals("Real Video Title", enriched?.title)
        assertEquals("https://cdn.example.com/thumb.jpg", enriched?.thumbnailUrl)
        assertEquals(245L, enriched?.durationSeconds)

        // Fallback destination log update without thumbnail/duration must not wipe existing values
        repo.updateMetadata(
            id = "meta-1",
            title = "Fallback Filename Title",
            thumbnailUrl = null,
            durationSeconds = 0L,
            formatLabel = "MP4 1080p"
        )

        val afterFallback = repo.getTask("meta-1")
        assertEquals("Fallback Filename Title", afterFallback?.title)
        assertEquals("https://cdn.example.com/thumb.jpg", afterFallback?.thumbnailUrl)
        assertEquals(245L, afterFallback?.durationSeconds)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `updateLiveProgress updates in-memory flow without re-emitting allTasks and flushes on pause`() = runTest {
        val repo = DownloadRepository(FakeDownloadDao())
        repo.createTask(
            id = "live-1",
            url = "https://example.com/live",
            title = "Live Video"
        )
        repo.updateStatus("live-1", DownloadStatus.DOWNLOADING)

        var allTasksEmissions = 0
        val collectorJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.allTasks.collect { allTasksEmissions++ }
        }

        val initialEmissions = allTasksEmissions
        assertEquals(1, initialEmissions)

        repo.updateLiveProgress(
            id = "live-1",
            progress = 33.3f,
            downloadedBytes = 333_000L,
            totalBytes = 1_000_000L,
            speed = "6.5 MB/s",
            eta = "00:10"
        )
        repo.updateLiveProgress(
            id = "live-1",
            progress = 67.5f,
            downloadedBytes = 675_000L,
            totalBytes = 1_000_000L,
            speed = "7.2 MB/s",
            eta = "00:05"
        )

        // Room allTasks must NOT re-emit on live progress ticks
        assertEquals(initialEmissions, allTasksEmissions)
        assertEquals(
            LiveProgress(
                progress = 67.5f,
                downloadedBytes = 675_000L,
                totalBytes = 1_000_000L,
                speed = "7.2 MB/s",
                eta = "00:05"
            ),
            repo.liveProgress.value["live-1"]
        )

        // Pausing flushes latest progress to Room and clears the live entry
        repo.updateStatus("live-1", DownloadStatus.PAUSED)
        assertNull(repo.liveProgress.value["live-1"])

        val pausedTask = repo.getTask("live-1")
        assertEquals(DownloadStatus.PAUSED, pausedTask?.status)
        assertEquals(67.5f, pausedTask?.progress)
        assertEquals(675_000L, pausedTask?.downloadedBytes)
        assertEquals(1_000_000L, pausedTask?.totalBytes)
        assertEquals("", pausedTask?.speed)
        assertEquals("", pausedTask?.eta)

        collectorJob.cancel()
    }

    @Test
    fun `markCompleted, deleteTaskById, and reconcileInterruptedDownloads manage liveProgress entries`() = runTest {
        val dao = FakeDownloadDao()
        val repo = DownloadRepository(dao)

        dao.upsertTask(
            DownloadTaskEntity(
                id = "t-complete",
                url = "https://example.com/1",
                title = "Complete Me",
                status = DownloadStatus.DOWNLOADING
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "t-orphan",
                url = "https://example.com/2",
                title = "Orphan",
                status = DownloadStatus.DOWNLOADING
            )
        )
        dao.upsertTask(
            DownloadTaskEntity(
                id = "t-active",
                url = "https://example.com/3",
                title = "Active",
                status = DownloadStatus.DOWNLOADING
            )
        )

        repo.updateLiveProgress("t-complete", 95f, 950L, 1000L, "5 MB/s", "00:01")
        repo.updateLiveProgress("t-orphan", 44f, 440L, 1000L, "4 MB/s", "00:10")
        repo.updateLiveProgress("t-active", 12f, 120L, 1000L, "2 MB/s", "00:30")

        repo.markCompleted("t-complete", "/sdcard/Download/out.mp4", 1000L)
        assertNull(repo.liveProgress.value["t-complete"])

        val recovered = repo.reconcileInterruptedDownloads(activeTaskIds = setOf("t-active"))
        assertEquals(1, recovered)
        assertNull(repo.liveProgress.value["t-orphan"])
        assertEquals(44f, repo.getTask("t-orphan")?.progress)
        assertEquals(DownloadStatus.PAUSED, repo.getTask("t-orphan")?.status)
        assertNotNull(repo.liveProgress.value["t-active"])

        repo.deleteTaskById("t-active")
        assertNull(repo.liveProgress.value["t-active"])
    }
}
