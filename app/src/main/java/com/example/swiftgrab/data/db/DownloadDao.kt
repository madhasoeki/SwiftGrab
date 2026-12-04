package com.example.swiftgrab.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN (:statuses) ORDER BY createdAt DESC")
    fun observeTasksByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN (:statuses) ORDER BY createdAt ASC")
    fun observeTasksByStatusesAsc(statuses: List<DownloadStatus>): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    fun observeTaskById(id: String): Flow<DownloadTaskEntity?>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getTaskById(id: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = :status ORDER BY createdAt ASC")
    suspend fun getTasksByStatus(status: DownloadStatus): List<DownloadTaskEntity>

    @Upsert
    suspend fun upsertTask(task: DownloadTaskEntity)

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query(
        """
        UPDATE download_tasks
        SET progress = :progress,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            speed = :speed,
            eta = :eta,
            updatedAt = :updatedAt
        WHERE id = :id AND status = :activeStatus
        """
    )
    suspend fun updateProgress(
        id: String,
        progress: Float,
        downloadedBytes: Long,
        totalBytes: Long,
        speed: String,
        eta: String,
        activeStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE download_tasks
        SET title = CASE WHEN :title != '' THEN :title ELSE title END,
            thumbnailUrl = COALESCE(:thumbnailUrl, thumbnailUrl),
            durationSeconds = CASE WHEN :durationSeconds > 0 THEN :durationSeconds ELSE durationSeconds END,
            formatLabel = CASE WHEN :formatLabel != '' THEN :formatLabel ELSE formatLabel END,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateMetadata(
        id: String,
        title: String,
        thumbnailUrl: String?,
        durationSeconds: Long = 0L,
        formatLabel: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE download_tasks
        SET status = :downloadingStatus,
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE id = :id AND status = :queuedStatus
        """
    )
    suspend fun claimQueuedTask(
        id: String,
        queuedStatus: DownloadStatus = DownloadStatus.QUEUED,
        downloadingStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE download_tasks
        SET status = :pausedStatus,
            progress = CASE WHEN :progress IS NOT NULL AND :progress >= 0 THEN :progress ELSE progress END,
            downloadedBytes = CASE WHEN :downloadedBytes IS NOT NULL AND :downloadedBytes >= 0 THEN :downloadedBytes ELSE downloadedBytes END,
            totalBytes = CASE WHEN :totalBytes IS NOT NULL AND :totalBytes >= 0 THEN :totalBytes ELSE totalBytes END,
            speed = '',
            eta = '',
            updatedAt = :updatedAt
        WHERE id = :id AND status IN (:queuedStatus, :downloadingStatus)
        """
    )
    suspend fun pauseIfActive(
        id: String,
        progress: Float? = null,
        downloadedBytes: Long? = null,
        totalBytes: Long? = null,
        queuedStatus: DownloadStatus = DownloadStatus.QUEUED,
        downloadingStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        pausedStatus: DownloadStatus = DownloadStatus.PAUSED,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE download_tasks
        SET status = :canceledStatus,
            errorMessage = NULL,
            speed = '',
            eta = '',
            updatedAt = :updatedAt
        WHERE id = :id AND status != :completedStatus
        """
    )
    suspend fun cancelIfNotCompleted(
        id: String,
        canceledStatus: DownloadStatus = DownloadStatus.CANCELED,
        completedStatus: DownloadStatus = DownloadStatus.COMPLETED,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE download_tasks
        SET status = :status,
            errorMessage = :errorMessage,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorMessage: String? = null,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Transaction
    suspend fun flushProgressAndUpdateStatus(
        id: String,
        status: DownloadStatus,
        errorMessage: String? = null,
        progress: Float?,
        downloadedBytes: Long?,
        totalBytes: Long?,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        if (progress != null && downloadedBytes != null && totalBytes != null) {
            updateProgress(
                id = id,
                progress = progress,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speed = "",
                eta = "",
                updatedAt = updatedAt
            )
        }
        updateStatus(id = id, status = status, errorMessage = errorMessage, updatedAt = updatedAt)
    }

    @Query(
        """
        UPDATE download_tasks
        SET status = :completedStatus,
            progress = 100.0,
            outputPath = :outputPath,
            totalBytes = CASE WHEN :totalBytes > 0 THEN :totalBytes ELSE totalBytes END,
            downloadedBytes = CASE WHEN :totalBytes > 0 THEN :totalBytes ELSE downloadedBytes END,
            speed = '',
            eta = '',
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE id = :id AND status != :canceledStatus
        """
    )
    suspend fun markCompleted(
        id: String,
        outputPath: String,
        totalBytes: Long,
        completedStatus: DownloadStatus = DownloadStatus.COMPLETED,
        canceledStatus: DownloadStatus = DownloadStatus.CANCELED,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE download_tasks
        SET status = :pausedStatus,
            speed = '',
            eta = '',
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE status = :downloadingStatus
        """
    )
    suspend fun reconcileDownloadingTasksToPaused(
        downloadingStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        pausedStatus: DownloadStatus = DownloadStatus.PAUSED,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE download_tasks
        SET status = :pausedStatus,
            speed = '',
            eta = '',
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE status = :downloadingStatus AND id NOT IN (:activeTaskIds)
        """
    )
    suspend fun reconcileDownloadingTasksNotIn(
        activeTaskIds: Set<String>,
        downloadingStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        pausedStatus: DownloadStatus = DownloadStatus.PAUSED,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE download_tasks
        SET status = :pausedStatus,
            speed = '',
            eta = '',
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE id = :id AND status = :downloadingStatus
        """
    )
    suspend fun reconcileDownloadingTaskToPaused(
        id: String,
        downloadingStatus: DownloadStatus = DownloadStatus.DOWNLOADING,
        pausedStatus: DownloadStatus = DownloadStatus.PAUSED,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Transaction
    suspend fun flushProgressAndReconcileToPaused(
        id: String,
        progress: Float?,
        downloadedBytes: Long?,
        totalBytes: Long?,
        updatedAt: Long = System.currentTimeMillis()
    ): Int {
        if (progress != null && downloadedBytes != null && totalBytes != null) {
            updateProgress(
                id = id,
                progress = progress,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speed = "",
                eta = "",
                updatedAt = updatedAt
            )
        }
        return reconcileDownloadingTaskToPaused(id = id, updatedAt = updatedAt)
    }

    @Delete
    suspend fun deleteTask(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: String)

    @Query("DELETE FROM download_tasks WHERE status = :completedStatus")
    suspend fun deleteCompletedTasks(completedStatus: DownloadStatus = DownloadStatus.COMPLETED)
}
