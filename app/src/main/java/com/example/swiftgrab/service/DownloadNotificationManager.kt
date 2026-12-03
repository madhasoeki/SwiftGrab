package com.example.swiftgrab.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.example.swiftgrab.R
import com.example.swiftgrab.SwiftGrabApp
import com.example.swiftgrab.ui.MainActivity
import com.example.swiftgrab.ui.NotificationFileActionActivity
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

internal data class ActiveDownloadSnapshot(
    val taskId: String,
    val title: String,
    val progress: Float,
    val speed: String,
    val eta: String
)

/**
 * Mengelola seluruh pembangunan notifikasi dan isolasi ID notifikasi untuk unduhan aktif,
 * terjeda, selesai, maupun gagal agar tidak saling menimpa.
 */
internal class DownloadNotificationManager(
    private val context: Context,
    private val notificationManager: NotificationManager
) {
    private val notificationLock = Any()
    private val activeSnapshots = LinkedHashMap<String, ActiveDownloadSnapshot>()
    private val postedActiveChildIds = mutableSetOf<String>()

    fun buildInitialNotification(): Notification {
        val openAppPendingIntent = createOpenAppPendingIntent()

        return NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_stat_swiftgrab)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.download_preparing))
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun updateActiveProgress(
        taskId: String,
        title: String,
        progress: Float,
        speed: String,
        eta: String
    ) {
        synchronized(notificationLock) {
            activeSnapshots[taskId] = ActiveDownloadSnapshot(
                taskId = taskId,
                title = title,
                progress = progress.coerceIn(0f, 100f),
                speed = speed,
                eta = eta
            )
            publishActiveForegroundNotificationLocked()
        }
    }

    fun removeActiveTask(taskId: String) {
        synchronized(notificationLock) {
            activeSnapshots.remove(taskId)
            if (postedActiveChildIds.remove(taskId)) {
                notificationManager.cancel(activeTaskNotificationId(taskId))
            }
            if (activeSnapshots.isNotEmpty()) {
                publishActiveForegroundNotificationLocked()
            }
        }
    }

    fun clearActiveTasks() {
        synchronized(notificationLock) {
            activeSnapshots.clear()
            postedActiveChildIds.forEach { taskId ->
                notificationManager.cancel(activeTaskNotificationId(taskId))
            }
            postedActiveChildIds.clear()
        }
    }

    private fun publishActiveForegroundNotificationLocked() {
        val snapshots = activeSnapshots.values.toList()
        if (snapshots.isEmpty()) return

        if (snapshots.size == 1) {
            val single = snapshots.first()
            if (postedActiveChildIds.remove(single.taskId)) {
                notificationManager.cancel(activeTaskNotificationId(single.taskId))
            }
            notificationManager.notify(NOTIFICATION_FOREGROUND_ID, buildSingleProgressNotification(single))
        } else {
            notificationManager.notify(NOTIFICATION_FOREGROUND_ID, buildAggregateProgressNotification(snapshots))
            snapshots.forEach { snap ->
                postedActiveChildIds.add(snap.taskId)
                notificationManager.notify(
                    activeTaskNotificationId(snap.taskId),
                    buildSingleProgressNotification(snap)
                )
            }
        }
    }

    private fun buildSingleProgressNotification(snapshot: ActiveDownloadSnapshot): Notification {
        val openAppPendingIntent = createOpenAppPendingIntent()
        val pausePendingIntent = createActionPendingIntent(DownloadActionReceiver.ACTION_PAUSE, snapshot.taskId)
        val cancelPendingIntent = createActionPendingIntent(DownloadActionReceiver.ACTION_CANCEL, snapshot.taskId)

        val percentInt = snapshot.progress.toInt().coerceIn(0, 100)
        val contentText = buildString {
            append("$percentInt%")
            if (snapshot.speed.isNotEmpty()) append(" • ${snapshot.speed}")
            if (snapshot.eta.isNotEmpty()) {
                append(context.getString(R.string.notification_eta_remaining, snapshot.eta))
            }
        }

        return NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_stat_swiftgrab)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(snapshot.title.ifBlank { context.getString(R.string.app_name) })
            .setContentText(contentText)
            .setProgress(100, percentInt, snapshot.progress <= 0f)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_pause,
                context.getString(R.string.action_pause),
                pausePendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                cancelPendingIntent
            )
            .build()
    }

    private fun buildAggregateProgressNotification(snapshots: List<ActiveDownloadSnapshot>): Notification {
        val openAppPendingIntent = createOpenAppPendingIntent()
        val avgProgress = snapshots.map { it.progress }.average().toFloat().roundToInt().coerceIn(0, 100)
        val indeterminate = snapshots.all { it.progress <= 0f }

        val inboxStyle = NotificationCompat.InboxStyle()
        snapshots.take(5).forEach { snap ->
            val pct = snap.progress.toInt().coerceIn(0, 100)
            val label = snap.title.ifBlank { context.getString(R.string.notification_default_task_title) }
            val detail = if (snap.speed.isNotEmpty()) "$pct% • ${snap.speed}" else "$pct%"
            inboxStyle.addLine("$label ($detail)")
        }

        val summaryTitle = context.resources.getQuantityString(
            R.plurals.notification_multi_downloading_title,
            snapshots.size,
            snapshots.size,
            avgProgress
        )
        val firstLine = snapshots.firstOrNull()?.let {
            "${it.title.ifBlank { context.getString(R.string.notification_default_task_title) }} (${it.progress.toInt().coerceIn(0, 100)}%)"
        }.orEmpty()

        return NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_stat_swiftgrab)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(summaryTitle)
            .setContentText(firstLine)
            .setStyle(inboxStyle)
            .setProgress(100, avgProgress, indeterminate)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun updatePausedNotification(taskId: String, title: String, progress: Float) {
        val openAppPendingIntent = createOpenAppPendingIntent()
        val resumePendingIntent = createActionPendingIntent(DownloadActionReceiver.ACTION_RESUME, taskId)
        val cancelPendingIntent = createActionPendingIntent(DownloadActionReceiver.ACTION_CANCEL, taskId)

        val percentInt = progress.toInt().coerceIn(0, 100)
        val notification = NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_PROGRESS_ID)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(title.ifBlank { context.getString(R.string.app_name) })
            .setContentText("${context.getString(R.string.download_paused)} ($percentInt%)")
            .setProgress(100, percentInt, false)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_play,
                context.getString(R.string.action_resume),
                resumePendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                cancelPendingIntent
            )
            .build()

        notificationManager.notify(pausedNotificationId(taskId), notification)
    }

    fun cancelPausedNotification(taskId: String) {
        notificationManager.cancel(pausedNotificationId(taskId))
    }

    fun cancelForegroundNotification() {
        notificationManager.cancel(NOTIFICATION_FOREGROUND_ID)
    }

    fun showCompletedNotification(taskId: String, title: String, filePath: String, fileSize: Long) {
        val openAppPendingIntent = createOpenAppPendingIntent()
        val notificationId = terminalNotificationId(taskId)
        val sizeFormatted = if (fileSize > 0) " • ${formatBytes(fileSize)}" else ""
        val fallbackName = if (filePath.startsWith("content://", ignoreCase = true)) {
            filePath.substringAfterLast("%2F").substringAfterLast("/")
        } else {
            File(filePath).name
        }

        val builder = NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_COMPLETE_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(context.getString(R.string.download_completed))
            .setContentText("${title.ifBlank { fallbackName }}$sizeFormatted")
            .setContentIntent(openAppPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        if (filePath.isNotBlank()) {
            val openFilePendingIntent = createFileActionPendingIntent(
                action = NotificationFileActionActivity.ACTION_OPEN_FILE,
                taskId = taskId,
                filePath = filePath,
                notificationId = notificationId
            )
            val shareFilePendingIntent = createFileActionPendingIntent(
                action = NotificationFileActionActivity.ACTION_SHARE_FILE,
                taskId = taskId,
                filePath = filePath,
                notificationId = notificationId
            )
            builder
                .addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.action_open),
                    openFilePendingIntent
                )
                .addAction(
                    android.R.drawable.ic_menu_share,
                    context.getString(R.string.action_share),
                    shareFilePendingIntent
                )
        }

        notificationManager.notify(notificationId, builder.build())
    }

    fun showFailedNotification(taskId: String, title: String, errorMessage: String) {
        val resumePendingIntent = createActionPendingIntent(DownloadActionReceiver.ACTION_RESUME, taskId)
        val notificationId = terminalNotificationId(taskId)
        val fallbackTitle = context.getString(R.string.notification_default_task_title)

        val notification = NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_COMPLETE_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(context.getString(R.string.download_failed))
            .setContentText("${title.ifBlank { fallbackTitle }}: $errorMessage")
            .setContentIntent(createOpenAppPendingIntent())
            .addAction(
                android.R.drawable.ic_menu_rotate,
                context.getString(R.string.action_retry),
                resumePendingIntent
            )
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(notificationId, notification)
    }

    fun showServiceStartFailedNotification(taskId: String) {
        val notification = NotificationCompat.Builder(context, SwiftGrabApp.CHANNEL_COMPLETE_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setColor(NOTIFICATION_BRAND_COLOR)
            .setContentTitle(context.getString(R.string.notification_service_start_failed_title))
            .setContentText(context.getString(R.string.notification_service_start_failed_desc))
            .setContentIntent(createOpenAppPendingIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(terminalNotificationId("fgs_$taskId"), notification)
    }

    private fun createOpenAppPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createActionPendingIntent(action: String, taskId: String): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            this.action = action
            data = NotificationFileActionActivity.buildActionDataUriString(taskId, action).toUri()
            putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
        }
        val requestCode = buildActionRequestCode(taskId, action)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createFileActionPendingIntent(
        action: String,
        taskId: String,
        filePath: String,
        notificationId: Int
    ): PendingIntent {
        val intent = NotificationFileActionActivity.createIntent(
            context = context,
            taskId = taskId,
            action = action,
            filePath = filePath,
            notificationId = notificationId
        )
        val requestCode = buildActionRequestCode(taskId, action)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        const val NOTIFICATION_FOREGROUND_ID = 1001
        private const val NOTIFICATION_BRAND_COLOR = 0xFFF04A24.toInt()

        fun pausedNotificationId(taskId: String): Int =
            0x1000_0000 or (taskId.hashCode() and 0x0FFF_FFFF)

        fun terminalNotificationId(taskId: String): Int =
            0x2000_0000 or (taskId.hashCode() and 0x0FFF_FFFF)

        fun activeTaskNotificationId(taskId: String): Int =
            0x3000_0000 or (taskId.hashCode() and 0x0FFF_FFFF)

        internal fun buildActionRequestCode(taskId: String, action: String): Int {
            return (taskId.hashCode() * 31) + action.hashCode()
        }

        internal fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes.toDouble() / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
    }
}
