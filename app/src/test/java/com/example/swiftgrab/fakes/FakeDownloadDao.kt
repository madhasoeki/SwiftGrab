package com.example.swiftgrab.fakes

import com.example.swiftgrab.data.db.DownloadDao
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Implementasi in-memory palsu (Fake) untuk [DownloadDao] yang digunakan bersama pada unit test.
 */
class FakeDownloadDao : DownloadDao {
    private val tasks = MutableStateFlow<Map<String, DownloadTaskEntity>>(emptyMap())

    override fun observeAllTasks(): Flow<List<DownloadTaskEntity>> =
        tasks.map { map -> map.values.sortedByDescending { it.createdAt } }

    override fun observeTasksByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadTaskEntity>> =
        tasks.map { map ->
            map.values.filter { it.status in statuses }.sortedByDescending { it.createdAt }
        }

    override fun observeTasksByStatusesAsc(statuses: List<DownloadStatus>): Flow<List<DownloadTaskEntity>> =
        tasks.map { map ->
            map.values.filter { it.status in statuses }.sortedBy { it.createdAt }
        }

    override fun observeTaskById(id: String): Flow<DownloadTaskEntity?> =
        tasks.map { it[id] }

    override suspend fun getTaskById(id: String): DownloadTaskEntity? =
        tasks.value[id]

    override suspend fun getTasksByStatus(status: DownloadStatus): List<DownloadTaskEntity> =
        tasks.value.values.filter { it.status == status }.sortedBy { it.createdAt }

    override suspend fun upsertTask(task: DownloadTaskEntity) {
        tasks.value = tasks.value + (task.id to task)
    }

    override suspend fun updateTask(task: DownloadTaskEntity) {
        tasks.value = tasks.value + (task.id to task)
    }

    override suspend fun updateProgress(
        id: String,
        progress: Float,
        downloadedBytes: Long,
        totalBytes: Long,
        speed: String,
        eta: String,
        activeStatus: DownloadStatus,
        updatedAt: Long
    ) {
        val current = tasks.value[id] ?: return
        if (current.status != activeStatus) return
        tasks.value = tasks.value + (
            id to current.copy(
                progress = progress,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speed = speed,
                eta = eta,
                updatedAt = updatedAt
            )
        )
    }

    override suspend fun updateMetadata(
        id: String,
        title: String,
        thumbnailUrl: String?,
        durationSeconds: Long,
        formatLabel: String,
        updatedAt: Long
    ) {
        val current = tasks.value[id] ?: return
        tasks.value = tasks.value + (
            id to current.copy(
                title = title.ifEmpty { current.title },
                thumbnailUrl = thumbnailUrl ?: current.thumbnailUrl,
                durationSeconds = if (durationSeconds > 0L) durationSeconds else current.durationSeconds,
                formatLabel = formatLabel.ifEmpty { current.formatLabel },
                updatedAt = updatedAt
            )
        )
    }

    override suspend fun claimQueuedTask(
        id: String,
        queuedStatus: DownloadStatus,
        downloadingStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        val current = tasks.value[id] ?: return 0
        if (current.status != queuedStatus) return 0
        tasks.value = tasks.value + (
            id to current.copy(
                status = downloadingStatus,
                errorMessage = null,
                updatedAt = updatedAt
            )
        )
        return 1
    }

    override suspend fun pauseIfActive(
        id: String,
        progress: Float?,
        downloadedBytes: Long?,
        totalBytes: Long?,
        queuedStatus: DownloadStatus,
        downloadingStatus: DownloadStatus,
        pausedStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        val current = tasks.value[id] ?: return 0
        if (current.status != queuedStatus && current.status != downloadingStatus) return 0
        tasks.value = tasks.value + (
            id to current.copy(
                status = pausedStatus,
                progress = if (progress != null && progress >= 0f) progress else current.progress,
                downloadedBytes = if (downloadedBytes != null && downloadedBytes >= 0L) downloadedBytes else current.downloadedBytes,
                totalBytes = if (totalBytes != null && totalBytes >= 0L) totalBytes else current.totalBytes,
                speed = "",
                eta = "",
                updatedAt = updatedAt
            )
        )
        return 1
    }

    override suspend fun cancelIfNotCompleted(
        id: String,
        canceledStatus: DownloadStatus,
        completedStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        val current = tasks.value[id] ?: return 0
        if (current.status == completedStatus) return 0
        tasks.value = tasks.value + (
            id to current.copy(
                status = canceledStatus,
                errorMessage = null,
                speed = "",
                eta = "",
                updatedAt = updatedAt
            )
        )
        return 1
    }

    override suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorMessage: String?,
        updatedAt: Long
    ) {
        val current = tasks.value[id] ?: return
        tasks.value = tasks.value + (
            id to current.copy(
                status = status,
                errorMessage = errorMessage,
                updatedAt = updatedAt
            )
        )
    }

    override suspend fun reconcileDownloadingTasksToPaused(
        downloadingStatus: DownloadStatus,
        pausedStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        var updated = 0
        val nextMap = tasks.value.mapValues { (_, task) ->
            if (task.status == downloadingStatus) {
                updated++
                task.copy(
                    status = pausedStatus,
                    speed = "",
                    eta = "",
                    errorMessage = null,
                    updatedAt = updatedAt
                )
            } else {
                task
            }
        }
        tasks.value = nextMap
        return updated
    }

    override suspend fun reconcileDownloadingTasksNotIn(
        activeTaskIds: Set<String>,
        downloadingStatus: DownloadStatus,
        pausedStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        var updated = 0
        val nextMap = tasks.value.mapValues { (_, task) ->
            if (task.status == downloadingStatus && task.id !in activeTaskIds) {
                updated++
                task.copy(
                    status = pausedStatus,
                    speed = "",
                    eta = "",
                    errorMessage = null,
                    updatedAt = updatedAt
                )
            } else {
                task
            }
        }
        tasks.value = nextMap
        return updated
    }

    override suspend fun reconcileDownloadingTaskToPaused(
        id: String,
        downloadingStatus: DownloadStatus,
        pausedStatus: DownloadStatus,
        updatedAt: Long
    ): Int {
        val current = tasks.value[id] ?: return 0
        if (current.status != downloadingStatus) return 0
        tasks.value = tasks.value + (
            id to current.copy(
                status = pausedStatus,
                speed = "",
                eta = "",
                errorMessage = null,
                updatedAt = updatedAt
            )
        )
        return 1
    }

    override suspend fun markCompleted(
        id: String,
        outputPath: String,
        totalBytes: Long,
        completedStatus: DownloadStatus,
        canceledStatus: DownloadStatus,
        updatedAt: Long
    ) {
        val current = tasks.value[id] ?: return
        if (current.status == canceledStatus) return
        tasks.value = tasks.value + (
            id to current.copy(
                status = completedStatus,
                progress = 100f,
                outputPath = outputPath,
                totalBytes = if (totalBytes > 0) totalBytes else current.totalBytes,
                downloadedBytes = if (totalBytes > 0) totalBytes else current.downloadedBytes,
                speed = "",
                eta = "",
                errorMessage = null,
                updatedAt = updatedAt
            )
        )
    }

    override suspend fun deleteTask(task: DownloadTaskEntity) {
        tasks.value = tasks.value - task.id
    }

    override suspend fun deleteTaskById(id: String) {
        tasks.value = tasks.value - id
    }

    override suspend fun deleteCompletedTasks(completedStatus: DownloadStatus) {
        tasks.value = tasks.value.filterValues { it.status != completedStatus }
    }
}
