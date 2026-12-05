package com.example.data.repository

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.local.BookmarkEntity
import com.example.data.local.BrowserDao
import com.example.data.local.HistoryEntity
import com.example.data.local.MediaItemEntity
import com.example.data.local.MediaLibraryDao
import com.example.data.local.PlaylistDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistEntryEntity
import com.example.data.local.VaultDao
import com.example.data.local.VaultFileEntity
import com.example.data.network.LinkAnalyzer
import com.example.data.preferences.AppPreferences
import com.example.security.VaultCryptoManager
import com.example.storage.ScopedStorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.UUID

class LibraryRepository(
    private val context: Context,
    private val mediaDao: MediaLibraryDao,
    private val playlistDao: PlaylistDao,
    private val storageHelper: ScopedStorageHelper
) {
    val libraryItems: Flow<List<MediaItemEntity>> = mediaDao.observeLibrary()
    val playlists: Flow<List<PlaylistEntity>> = playlistDao.observePlaylists()

    fun observePlaylistItems(playlistId: Long): Flow<List<MediaItemEntity>> =
        playlistDao.observePlaylistItems(playlistId)

    suspend fun getById(id: Long): MediaItemEntity? = mediaDao.getById(id)

    suspend fun importDeviceUri(uri: Uri): MediaItemEntity? = withContext(Dispatchers.IO) {
        runCatching {
            val doc = DocumentFile.fromSingleUri(context, uri)
            val fileName = doc?.name ?: "media_${System.currentTimeMillis()}"
            val mimeType = context.contentResolver.getType(uri)
                ?: LinkAnalyzer.guessMimeFromExtension(fileName.substringAfterLast('.', ""))
            val size = doc?.length() ?: 0L

            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val item = MediaItemEntity(
                title = fileName.substringBeforeLast('.'),
                fileName = fileName,
                filePath = null,
                contentUri = uri.toString(),
                mimeType = mimeType,
                category = LinkAnalyzer.categorize(mimeType, fileName),
                sizeBytes = size
            )
            val id = mediaDao.insert(item)
            item.copy(id = id)
        }.getOrNull()
    }

    suspend fun renameItem(item: MediaItemEntity, newBaseTitle: String) = withContext(Dispatchers.IO) {
        val ext = item.fileName.substringAfterLast('.', "")
        val safeTitle = newBaseTitle.trim().ifBlank { item.title }
        val newFileName = if (ext.isNotBlank()) "$safeTitle.$ext" else safeTitle
        storageHelper.renameMediaFile(item.contentUri, item.filePath, newFileName)
        mediaDao.rename(item.id, safeTitle, newFileName)
    }

    suspend fun deleteItem(item: MediaItemEntity) = withContext(Dispatchers.IO) {
        storageHelper.deleteMediaFile(item.contentUri, item.filePath)
        mediaDao.deleteById(item.id)
    }

    suspend fun attachSubtitle(itemId: Long, subtitleUri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                subtitleUri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        mediaDao.attachSubtitle(itemId, subtitleUri.toString())
    }

    suspend fun createPlaylist(name: String): Long =
        playlistDao.insertPlaylist(PlaylistEntity(name = name.trim()))

    suspend fun addToPlaylist(playlistId: Long, mediaItemId: Long) {
        playlistDao.insertEntry(
            PlaylistEntryEntity(
                playlistId = playlistId,
                mediaItemId = mediaItemId,
                position = (System.currentTimeMillis() / 1000L).toInt()
            )
        )
    }

    suspend fun deletePlaylist(playlistId: Long) = playlistDao.deletePlaylist(playlistId)
}

class BrowserRepository(private val browserDao: BrowserDao) {
    val bookmarks: Flow<List<BookmarkEntity>> = browserDao.observeBookmarks()
    val history: Flow<List<HistoryEntity>> = browserDao.observeHistory()

    suspend fun addBookmark(title: String, url: String) {
        browserDao.insertBookmark(BookmarkEntity(title = title.ifBlank { url }, url = url))
    }

    suspend fun deleteBookmark(id: Long) = browserDao.deleteBookmark(id)

    suspend fun recordHistory(title: String, url: String) {
        if (url.startsWith("http")) {
            browserDao.insertHistory(HistoryEntity(title = title.ifBlank { url }, url = url))
        }
    }

    suspend fun clearHistory() = browserDao.clearHistory()
}

class VaultRepository(
    private val context: Context,
    private val vaultDao: VaultDao,
    private val mediaDao: MediaLibraryDao,
    private val cryptoManager: VaultCryptoManager,
    private val storageHelper: ScopedStorageHelper,
    private val preferences: AppPreferences
) {
    val vaultFiles: Flow<List<VaultFileEntity>> = vaultDao.observeVaultFiles()

    suspend fun moveLibraryItemToVault(item: MediaItemEntity): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val encryptedName = "vault_${UUID.randomUUID()}.enc"
            val stream = storageHelper.openInputStream(item.contentUri, item.filePath) ?: return@withContext false
            val plainSize = stream.use { cryptoManager.encryptStreamToVault(it, encryptedName) }

            vaultDao.insert(
                VaultFileEntity(
                    originalName = item.fileName,
                    encryptedFileName = encryptedName,
                    originalMimeType = item.mimeType,
                    category = item.category,
                    sizeBytes = plainSize
                )
            )
            storageHelper.deleteMediaFile(item.contentUri, item.filePath)
            mediaDao.deleteById(item.id)
            true
        }.getOrDefault(false)
    }

    suspend fun importUriToVault(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val doc = DocumentFile.fromSingleUri(context, uri)
            val fileName = doc?.name ?: "secret_${System.currentTimeMillis()}"
            val mimeType = context.contentResolver.getType(uri)
                ?: LinkAnalyzer.guessMimeFromExtension(fileName.substringAfterLast('.', ""))
            val encryptedName = "vault_${UUID.randomUUID()}.enc"
            val stream = context.contentResolver.openInputStream(uri) ?: return@withContext false
            val plainSize = stream.use { cryptoManager.encryptStreamToVault(it, encryptedName) }

            vaultDao.insert(
                VaultFileEntity(
                    originalName = fileName,
                    encryptedFileName = encryptedName,
                    originalMimeType = mimeType,
                    category = LinkAnalyzer.categorize(mimeType, fileName),
                    sizeBytes = plainSize
                )
            )
            true
        }.getOrDefault(false)
    }

    suspend fun exportFromVaultToLibrary(vaultFile: VaultFileEntity): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val tempFile = cryptoManager.decryptToTempCacheFile(
                vaultFile.encryptedFileName,
                vaultFile.originalName
            )
            val settings = preferences.settingsFlow.first()
            val saved = storageHelper.saveTempFileToStorage(
                sourceFile = tempFile,
                desiredName = vaultFile.originalName,
                mimeType = vaultFile.originalMimeType,
                category = vaultFile.category,
                customFolderTreeUri = settings.saveFolderUri
            )
            tempFile.delete()

            mediaDao.insert(
                MediaItemEntity(
                    title = saved.finalFileName.substringBeforeLast('.'),
                    fileName = saved.finalFileName,
                    filePath = saved.localPath,
                    contentUri = saved.contentUri,
                    mimeType = vaultFile.originalMimeType,
                    category = vaultFile.category,
                    sizeBytes = saved.sizeBytes
                )
            )
            cryptoManager.deleteEncryptedFile(vaultFile.encryptedFileName)
            vaultDao.deleteById(vaultFile.id)
            true
        }.getOrDefault(false)
    }

    suspend fun decryptForPreview(vaultFile: VaultFileEntity) = withContext(Dispatchers.IO) {
        cryptoManager.decryptToTempCacheFile(vaultFile.encryptedFileName, vaultFile.originalName)
    }

    suspend fun deleteVaultFile(vaultFile: VaultFileEntity) = withContext(Dispatchers.IO) {
        cryptoManager.deleteEncryptedFile(vaultFile.encryptedFileName)
        vaultDao.deleteById(vaultFile.id)
    }
}
