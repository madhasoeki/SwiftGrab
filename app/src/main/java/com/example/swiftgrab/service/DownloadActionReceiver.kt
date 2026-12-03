package com.example.swiftgrab.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * BroadcastReceiver for handling notification action clicks (Pause, Resume, Cancel).
 * Marked with android:exported="false" to prevent external intent spoofing.
 */
class DownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return

        val action = intent.action ?: return
        if (action !in ALLOWED_ACTIONS) {
            Log.w(TAG, "Ignoring unsupported notification action: $action")
            return
        }
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)?.takeIf { it.isNotBlank() } ?: return

        Log.d(TAG, "Received notification action: $action for task: $taskId")

        val serviceIntent = Intent(context, DownloadForegroundService::class.java).apply {
            this.action = action
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val started = DownloadForegroundService.startForegroundServiceSafely(context, serviceIntent)
        if (!started) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null) {
                DownloadNotificationManager(context, nm).showServiceStartFailedNotification(taskId)
            }
        }
    }

    companion object {
        private const val TAG = "DownloadActionReceiver"
        const val ACTION_PAUSE = "com.example.swiftgrab.action.PAUSE"
        const val ACTION_RESUME = "com.example.swiftgrab.action.RESUME"
        const val ACTION_CANCEL = "com.example.swiftgrab.action.CANCEL"
        const val EXTRA_TASK_ID = "extra_task_id"
        internal val ALLOWED_ACTIONS = setOf(ACTION_PAUSE, ACTION_RESUME, ACTION_CANCEL)
    }
}
