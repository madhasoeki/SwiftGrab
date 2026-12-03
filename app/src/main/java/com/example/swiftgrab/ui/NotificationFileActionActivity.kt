package com.example.swiftgrab.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.swiftgrab.util.FileSharingHelper
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Activity transparan internal (non-exported) untuk menangani tombol aksi "Buka" dan "Bagikan"
 * pada notifikasi unduhan selesai melalui PendingIntent.getActivity agar patuh terhadap
 * pembatasan notification trampoline Android 12+.
 */
class NotificationFileActionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }

        val action = intent.action
        if (!isSupportedAction(action)) {
            finish()
            return
        }

        val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
        if (filePath.isNullOrBlank()) {
            finish()
            return
        }

        if (intent.hasExtra(EXTRA_NOTIFICATION_ID)) {
            val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.cancel(notificationId)
        }

        lifecycleScope.launch {
            try {
                when (action) {
                    ACTION_OPEN_FILE -> FileSharingHelper.openFileAsync(this@NotificationFileActionActivity, filePath)
                    ACTION_SHARE_FILE -> FileSharingHelper.shareFileAsync(this@NotificationFileActionActivity, filePath)
                }
            } finally {
                finish()
            }
        }
    }

    companion object {
        const val ACTION_OPEN_FILE = "com.example.swiftgrab.action.OPEN_FILE"
        const val ACTION_SHARE_FILE = "com.example.swiftgrab.action.SHARE_FILE"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

        internal fun isSupportedAction(action: String?): Boolean {
            return action == ACTION_OPEN_FILE || action == ACTION_SHARE_FILE
        }

        internal fun buildActionDataUriString(taskId: String, action: String): String {
            val encodedTaskId = URLEncoder.encode(taskId, StandardCharsets.UTF_8.name())
            val encodedAction = URLEncoder.encode(action, StandardCharsets.UTF_8.name())
            return "swiftgrab://task-action/$encodedTaskId/$encodedAction"
        }

        fun createIntent(
            context: Context,
            taskId: String,
            action: String,
            filePath: String,
            notificationId: Int
        ): Intent {
            require(taskId.isNotBlank()) { "Task ID must not be blank" }
            require(isSupportedAction(action)) { "Unsupported file notification action: $action" }
            return Intent(context, NotificationFileActionActivity::class.java).apply {
                this.action = action
                data = buildActionDataUriString(taskId, action).toUri()
                putExtra(EXTRA_FILE_PATH, filePath)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
        }
    }
}
