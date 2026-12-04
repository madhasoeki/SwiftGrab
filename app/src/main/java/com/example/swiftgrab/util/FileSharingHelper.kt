package com.example.swiftgrab.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.swiftgrab.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

object FileSharingHelper {

    private const val TAG = "FileSharingHelper"
    private const val SHARED_MEDIA_DIR = "shared_media"
    private const val SHARED_MEDIA_TTL_MS = 24 * 60 * 60 * 1000L

    private val FORBIDDEN_COPY_PREFIXES = listOf("/proc", "/sys", "/etc")

    suspend fun openFileAsync(context: Context, filePath: String) {
        val toastContext = context.applicationContext ?: context
        if (filePath.startsWith("content://", ignoreCase = true)) {
            openContentUriAsync(context, toastContext, filePath)
            return
        }

        val preparation = withContext(Dispatchers.IO) {
            prepareLocalFileForSharing(context, filePath)
        }
        preparation.onSuccess { (uri, mimeType) ->
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(toastContext, R.string.toast_no_app_to_open_file, Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException opening file: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_open_file_failed, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Error opening file: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_open_file_failed, Toast.LENGTH_SHORT).show()
            }
        }.onFailure { err ->
            val msgRes = if (err is FileNotFoundError) R.string.toast_file_not_found else R.string.toast_open_file_failed
            Toast.makeText(toastContext, msgRes, Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun shareFileAsync(context: Context, filePath: String) {
        val toastContext = context.applicationContext ?: context
        if (filePath.startsWith("content://", ignoreCase = true)) {
            shareContentUriAsync(context, toastContext, filePath)
            return
        }

        val preparation = withContext(Dispatchers.IO) {
            prepareLocalFileForSharing(context, filePath)
        }
        preparation.onSuccess { (uri, mimeType) ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                shareIntent,
                context.getString(R.string.share_chooser_title)
            ).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                context.startActivity(chooser)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException sharing file: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_share_file_failed, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Error sharing file: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_share_file_failed, Toast.LENGTH_SHORT).show()
            }
        }.onFailure { err ->
            val msgRes = if (err is FileNotFoundError) R.string.toast_file_not_found else R.string.toast_share_file_failed
            Toast.makeText(toastContext, msgRes, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun openContentUriAsync(context: Context, toastContext: Context, filePath: String) {
        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                val uri = filePath.toUri()
                val mimeType = resolveContentUriMimeType(context, uri)
                uri to mimeType
            }
        }
        prepared.onSuccess { (uri, mimeType) ->
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(toastContext, R.string.toast_no_app_to_open_file, Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException opening content URI: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_open_file_failed, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Error opening content URI: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_open_file_failed, Toast.LENGTH_SHORT).show()
            }
        }.onFailure { e ->
            Log.w(TAG, "Error resolving content URI for open: ${e.message}")
            Toast.makeText(toastContext, R.string.toast_open_file_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun shareContentUriAsync(context: Context, toastContext: Context, filePath: String) {
        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                val uri = filePath.toUri()
                val mimeType = resolveContentUriMimeType(context, uri)
                uri to mimeType
            }
        }
        prepared.onSuccess { (uri, mimeType) ->
            try {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(null, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(
                    shareIntent,
                    context.getString(R.string.share_chooser_title)
                ).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(chooser)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException sharing content URI: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_share_file_failed, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Error sharing content URI: ${e.message}")
                Toast.makeText(toastContext, R.string.toast_share_file_failed, Toast.LENGTH_SHORT).show()
            }
        }.onFailure { e ->
            Log.w(TAG, "Error resolving content URI for share: ${e.message}")
            Toast.makeText(toastContext, R.string.toast_share_file_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveContentUriMimeType(context: Context, uri: Uri): String {
        val resolver = context.contentResolver
        val directMime = runCatching { resolver.getType(uri) }.getOrNull()
        if (!directMime.isNullOrBlank() && !directMime.equals("application/octet-stream", ignoreCase = true)) {
            return directMime
        }
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: uri.lastPathSegment
        val ext = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        if (ext.isNotEmpty()) {
            val mimeFromExt = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: resolveFallbackMimeType(ext)
            if (mimeFromExt != "*/*") {
                return mimeFromExt
            }
        }
        return directMime ?: "*/*"
    }

    private class FileNotFoundError : Exception()

    private fun prepareLocalFileForSharing(context: Context, filePath: String): Result<Pair<Uri, String>> {
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            return Result.failure(FileNotFoundError())
        }
        val uri = resolveShareableUri(context, file)
            ?: return Result.failure(IllegalStateException("Unable to resolve FileProvider URI"))
        return Result.success(uri to getMimeType(file))
    }

    /**
     * Menghasilkan URI [FileProvider] apabila [file] berada di dalam root yang dikonfigurasi
     * (`Download/SwiftGrab/` atau penyimpanan aplikasi), atau membuat salinan sementara khusus
     * berbagi di `cache/shared_media/` untuk berkas eksternal di luar cakupan FileProvider
     * sambil menolak berkas internal privat aplikasi.
     */
    internal fun resolveShareableUri(context: Context, file: File): Uri? {
        if (!file.exists() || !file.isFile) return null
        return try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (_: IllegalArgumentException) {
            val cacheCopy = prepareShareCacheCopy(context, file) ?: return null
            try {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cacheCopy)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to expose shared_media cache copy via FileProvider: ${e.message}")
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun prepareShareCacheCopy(context: Context, file: File): File? {
        if (!file.exists() || !file.isFile) return null
        if (!isSafeToCopyToShareCache(context, file)) {
            Log.w(TAG, "Blocked copying restricted path to shared_media cache")
            return null
        }
        return try {
            val shareCacheDir = File(context.cacheDir, SHARED_MEDIA_DIR).apply {
                if (!exists()) {
                    mkdirs()
                } else {
                    pruneExpiredCacheFiles(this)
                }
            }
            val cacheFileName = buildStableCacheFileName(file)
            val cacheCopy = File(shareCacheDir, cacheFileName)
            if (!cacheCopy.exists() || cacheCopy.length() != file.length()) {
                val tempCopy = File(shareCacheDir, "$cacheFileName.${UUID.randomUUID()}.tmp")
                try {
                    FileInputStream(file).use { input ->
                        FileOutputStream(tempCopy).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (!tempCopy.renameTo(cacheCopy)) {
                        if (!cacheCopy.exists() || cacheCopy.length() != file.length()) {
                            tempCopy.copyTo(cacheCopy, overwrite = true)
                        }
                    }
                } finally {
                    runCatching { tempCopy.delete() }
                }
            }
            cacheCopy
        } catch (e: Exception) {
            Log.w(TAG, "Failed to prepare shared_media cache copy: ${e.message}")
            null
        }
    }

    internal fun isSafeToCopyToShareCache(context: Context, file: File): Boolean {
        val canonicalPath = runCatching { file.canonicalPath.replace('\\', '/') }.getOrNull() ?: return false
        val posixPath = if (canonicalPath.length >= 2 && canonicalPath[1] == ':') {
            canonicalPath.substring(2)
        } else {
            canonicalPath
        }
        for (prefix in FORBIDDEN_COPY_PREFIXES) {
            if (canonicalPath == prefix ||
                canonicalPath.startsWith("$prefix/") ||
                posixPath == prefix ||
                posixPath.startsWith("$prefix/")
            ) {
                return false
            }
        }
        val privateRoots = buildList {
            runCatching { context.dataDir }.getOrNull()?.let { add(it) }
            runCatching { context.filesDir }.getOrNull()?.let { add(it) }
            runCatching { context.cacheDir }.getOrNull()?.let { add(it) }
            runCatching { context.codeCacheDir }.getOrNull()?.let { add(it) }
            runCatching { context.noBackupFilesDir }.getOrNull()?.let { add(it) }
        }.mapNotNull { runCatching { it.canonicalPath.replace('\\', '/').trimEnd('/') }.getOrNull() }

        return privateRoots.none { root ->
            canonicalPath == root || canonicalPath.startsWith("$root/")
        }
    }

    internal fun pruneExpiredCacheFiles(shareCacheDir: File, nowMs: Long = System.currentTimeMillis()) {
        shareCacheDir.listFiles()?.forEach { child ->
            if (child.isFile && nowMs - child.lastModified() > SHARED_MEDIA_TTL_MS) {
                child.delete()
            }
        }
    }

    private fun buildStableCacheFileName(file: File): String {
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(6)
            .joinToString("") { "%02x".format(it) }
        val ext = file.extension.replace(Regex("[^A-Za-z0-9]"), "").take(16)
        val rawStem = if (ext.isNotEmpty()) file.nameWithoutExtension else file.name
        val safeStem = rawStem.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(100)
            .ifBlank { "media" }
        val extSuffix = if (ext.isNotEmpty()) ".$ext" else ""
        return "${digest}_$safeStem$extSuffix"
    }

    private fun getMimeType(file: File): String {
        val extension = file.extension.lowercase(Locale.ROOT)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        return mime ?: resolveFallbackMimeType(extension)
    }

    internal fun resolveFallbackMimeType(extension: String): String {
        return when (extension.lowercase(Locale.ROOT)) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            else -> "*/*"
        }
    }
}
