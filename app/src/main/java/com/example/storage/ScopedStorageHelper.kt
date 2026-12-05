package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.data.model.MediaCategory
import java.io.File
import java.io.InputStream

data class SavedFileResult(
    val contentUri: String,
    val localPath: String?,
    val finalFileName: String,
    val sizeBytes: Long
)

class ScopedStorageHelper(private val context: Context) {

    fun saveTempFileToStorage(
        sourceFile: File,
        desiredName: String,
        mimeType: String,
        category: MediaCategory,
        customFolderTreeUri: String?
    ): SavedFileResult {
        // 1. User-selected SAF folder
        if (!customFolderTreeUri.isNullOrBlank()) {
            runCatching {
                val treeUri = Uri.parse(customFolderTreeUri)
                val treeDir = DocumentFile.fromTreeUri(context, treeUri)
                if (treeDir != null && treeDir.canWrite()) {
                    val created = treeDir.createFile(mimeType, desiredName)
                    if (created != null) {
                        context.contentResolver.openOutputStream(created.uri)?.use { out ->
                            sourceFile.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        return SavedFileResult(
                            contentUri = created.uri.toString(),
                            localPath = null,
                            finalFileName = created.name ?: desiredName,
                            sizeBytes = sourceFile.length()
                        )
                    }
                }
            }
        }

        // 2. Scoped Storage MediaStore on Android 10+ (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val (collection, relativePath) = when (category) {
                MediaCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_MOVIES}/UnduhKu"
                MediaCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_MUSIC}/UnduhKu"
                MediaCategory.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_PICTURES}/UnduhKu"
                else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_DOWNLOADS}/UnduhKu"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, desiredName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val insertedUri = resolver.insert(collection, values)
            if (insertedUri != null) {
                try {
                    resolver.openOutputStream(insertedUri)?.use { out ->
                        sourceFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    val finishValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(insertedUri, finishValues, null, null)
                    return SavedFileResult(
                        contentUri = insertedUri.toString(),
                        localPath = null,
                        finalFileName = desiredName,
                        sizeBytes = sourceFile.length()
                    )
                } catch (_: Exception) {
                    resolver.delete(insertedUri, null, null)
                }
            }
        }

        // 3. App-scoped external files directory (zero permission on API 24-28 and fallback)
        val appDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "UnduhKu").apply {
            if (!exists()) mkdirs()
        }
        var target = File(appDir, desiredName)
        if (target.exists()) {
            val base = desiredName.substringBeforeLast('.')
            val ext = desiredName.substringAfterLast('.', "")
            target = File(appDir, "${base}_${System.currentTimeMillis()}.$ext")
        }
        sourceFile.inputStream().use { inp ->
            target.outputStream().use { out -> inp.copyTo(out) }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        return SavedFileResult(
            contentUri = uri.toString(),
            localPath = target.absolutePath,
            finalFileName = target.name,
            sizeBytes = target.length()
        )
    }

    fun openInputStream(contentUri: String, localPath: String?): InputStream? {
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.exists()) return f.inputStream()
        }
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(contentUri))
        }.getOrNull()
    }

    fun copyToTempFile(contentUri: String, localPath: String?, tempName: String): File? {
        val tempFile = File(context.cacheDir, "work_$tempName")
        openInputStream(contentUri, localPath)?.use { inp ->
            tempFile.outputStream().use { out -> inp.copyTo(out) }
            return tempFile
        }
        return null
    }

    fun renameMediaFile(contentUri: String, localPath: String?, newFileName: String): Boolean {
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.exists()) {
                return f.renameTo(File(f.parentFile, newFileName))
            }
        }
        return runCatching {
            val uri = Uri.parse(contentUri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.authority == MediaStore.AUTHORITY) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newFileName)
                }
                context.contentResolver.update(uri, values, null, null) > 0
            } else {
                DocumentFile.fromSingleUri(context, uri)?.renameTo(newFileName) == true
            }
        }.getOrDefault(false)
    }

    fun deleteMediaFile(contentUri: String, localPath: String?): Boolean {
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.exists()) f.delete()
        }
        return runCatching {
            val uri = Uri.parse(contentUri)
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null) > 0
            } else {
                true
            }
        }.getOrDefault(false)
    }

    fun createShareIntent(contentUri: String, localPath: String?, mimeType: String, title: String): Intent {
        val shareUri = if (!localPath.isNullOrBlank() && File(localPath).exists()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(localPath))
        } else {
            Uri.parse(contentUri)
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
