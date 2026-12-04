package com.example.swiftgrab.data.prefs

import androidx.annotation.StringRes
import com.example.swiftgrab.R

/**
 * Download format presets shown in Quick Format Sheet and used for One-Tap / Auto-Clipboard downloads.
 */
enum class DownloadPreset(
    val formatLabel: String,
    val displayTitle: String,
    val subtitle: String,
    @param:StringRes val displayTitleRes: Int,
    @param:StringRes val subtitleRes: Int,
    val audioOnly: Boolean,
    val formatSelector: String?
) {
    BEST_VIDEO(
        formatLabel = "MP4 Terbaik",
        displayTitle = "Video (MP4 Terbaik)",
        subtitle = "Resolusi tertinggi hingga 1080p/4K",
        displayTitleRes = R.string.preset_best_video_title,
        subtitleRes = R.string.preset_best_video_subtitle,
        audioOnly = false,
        formatSelector = "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best"
    ),
    DATA_SAVER(
        formatLabel = "MP4 720p",
        displayTitle = "Hemat Kuota (720p/480p)",
        subtitle = "Ukuran ringkas untuk menghemat kuota",
        displayTitleRes = R.string.preset_data_saver_title,
        subtitleRes = R.string.preset_data_saver_subtitle,
        audioOnly = false,
        formatSelector = "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best[height<=720]/best"
    ),
    AUDIO_ONLY(
        formatLabel = "MP3",
        displayTitle = "Audio Saja (MP3)",
        subtitle = "Audio MP3 berkualitas tinggi + thumbnail",
        displayTitleRes = R.string.preset_audio_only_title,
        subtitleRes = R.string.preset_audio_only_subtitle,
        audioOnly = true,
        formatSelector = null
    );

    companion object {
        fun fromName(name: String?): DownloadPreset {
            return entries.firstOrNull { it.name == name } ?: BEST_VIDEO
        }

        fun fromTask(
            formatLabel: String?,
            audioOnly: Boolean,
            presetName: String? = null
        ): DownloadPreset {
            if (!presetName.isNullOrBlank()) {
                entries.firstOrNull { it.name == presetName }?.let { return it }
            }
            if (audioOnly) return AUDIO_ONLY
            return when {
                formatLabel?.contains("720", ignoreCase = true) == true -> DATA_SAVER
                formatLabel?.contains("480", ignoreCase = true) == true -> DATA_SAVER
                else -> BEST_VIDEO
            }
        }
    }
}
