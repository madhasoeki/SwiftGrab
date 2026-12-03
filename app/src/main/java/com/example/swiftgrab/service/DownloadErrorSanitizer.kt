package com.example.swiftgrab.service

/**
 * Menyarikan pesan kesalahan dari yt-dlp/proses native agar ringkas dan ramah dibaca pengguna.
 */
internal object DownloadErrorSanitizer {
    private const val MAX_ERROR_MESSAGE_LENGTH = 240
    private val ERROR_PREFIX_REGEX = Regex("""^(?:ERROR:\s*)+""", RegexOption.IGNORE_CASE)

    fun sanitize(t: Throwable): String {
        val raw = t.message?.trim().orEmpty()
        if (raw.isEmpty()) return t.javaClass.simpleName.ifBlank { "Download failed" }

        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[debug]", ignoreCase = true) }
            .toList()

        if (lines.isEmpty()) {
            return "Download failed"
        }

        val errorLine = lines.lastOrNull { it.contains("ERROR:", ignoreCase = true) }
            ?: lines.lastOrNull()
            ?: return "Download failed"

        val cleaned = errorLine.replace(ERROR_PREFIX_REGEX, "").trim()
        val candidate = cleaned.ifBlank {
            lines.filterNot { it.replace(ERROR_PREFIX_REGEX, "").isBlank() }
                .lastOrNull()
                ?: "Download failed"
        }
        return if (candidate.length > MAX_ERROR_MESSAGE_LENGTH) {
            candidate.take(MAX_ERROR_MESSAGE_LENGTH - 1).trimEnd() + "…"
        } else {
            candidate
        }
    }
}
