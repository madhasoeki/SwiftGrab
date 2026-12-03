package com.example.swiftgrab.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.swiftgrab.R
import com.example.swiftgrab.service.MediaMetadataExtractor
import java.util.Locale

internal fun formatDuration(durationSeconds: Long): String =
    MediaMetadataExtractor.formatDuration(durationSeconds)

internal fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024 * 1024)
    return if (mb >= 1000) {
        String.format(Locale.US, "%.1f GB", mb / 1024)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}

@Composable
internal fun parseDisplayError(errorMessage: String?): String {
    if (errorMessage.isNullOrBlank()) return stringResource(R.string.task_error_generic)
    val lower = errorMessage.lowercase(Locale.ROOT)
    return when {
        lower.contains("no video could be found") -> stringResource(R.string.task_error_no_video)
        lower.contains("video unavailable") -> stringResource(R.string.task_error_unavailable)
        lower.contains("private video") || lower.contains("this tweet is from a private account") ->
            stringResource(R.string.task_error_private)
        lower.contains("sign in") || lower.contains("login required") ->
            stringResource(R.string.task_error_login_required)
        lower.contains("404") -> stringResource(R.string.task_error_404)
        lower.contains("403") -> stringResource(R.string.task_error_403)
        lower.contains("network") || lower.contains("timed out") || lower.contains("timeout") ->
            stringResource(R.string.task_error_network)
        else -> {
            val afterError = errorMessage.substringAfter("ERROR: ")
            val cleanLine = afterError.substringAfter(": ").substringBefore("\n").trim()
            cleanLine.ifBlank { errorMessage.substringBefore("\n").trim() }
        }
    }
}
