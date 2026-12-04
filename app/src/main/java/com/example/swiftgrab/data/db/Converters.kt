package com.example.swiftgrab.data.db

import android.util.Log
import androidx.room.TypeConverter

class Converters {
    @TypeConverter
    fun fromStatus(status: DownloadStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): DownloadStatus {
        return try {
            DownloadStatus.valueOf(value)
        } catch (_: IllegalArgumentException) {
            Log.w("Converters", "Unknown DownloadStatus value '$value'; falling back to FAILED")
            DownloadStatus.FAILED
        }
    }
}
