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

private val HTTP_403_REGEX =
    Regex("""\b(?:http(?:/\d(?:\.\d)?)?\s+(?:error\s+)?403|status(?:\s+code)?\s*[:=]?\s*403)\b""", RegexOption.IGNORE_CASE)
private val HTTP_404_REGEX =
    Regex("""\b(?:http(?:/\d(?:\.\d)?)?\s+(?:error\s+)?404|status(?:\s+code)?\s*[:=]?\s*404)\b""", RegexOption.IGNORE_CASE)
private val LEADING_ERROR_PREFIX_REGEX = Regex("""^(?:ERROR:\s*)+""", RegexOption.IGNORE_CASE)
private val LEADING_EXTRACTOR_TAG_REGEX = Regex("""^\[[^\]]+]\s*""")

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
        HTTP_404_REGEX.containsMatchIn(errorMessage) -> stringResource(R.string.task_error_404)
        HTTP_403_REGEX.containsMatchIn(errorMessage) -> stringResource(R.string.task_error_403)
        lower.contains("network") || lower.contains("timed out") || lower.contains("timeout") ->
            stringResource(R.string.task_error_network)
        else -> {
            val firstLine = errorMessage.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: return stringResource(R.string.task_error_generic)
            val withoutErrorPrefix = firstLine.replaceFirst(LEADING_ERROR_PREFIX_REGEX, "").trim()
            val hasExtractorTag = LEADING_EXTRACTOR_TAG_REGEX.containsMatchIn(withoutErrorPrefix)
            val strippedTag = withoutErrorPrefix.replaceFirst(LEADING_EXTRACTOR_TAG_REGEX, "").trim()
            val cleanLine = if (hasExtractorTag && strippedTag.contains(": ")) {
                strippedTag.substringAfter(": ").trim().ifBlank { strippedTag }
            } else {
                withoutErrorPrefix.ifBlank { strippedTag }
            }
            cleanLine.ifBlank { firstLine }
        }
    }
}
