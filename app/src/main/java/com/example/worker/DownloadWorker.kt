package com.example.worker

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.LombangApp
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.local.MediaItemEntity
import com.example.data.model.DownloadStatus
import com.example.data.network.OkHttpProvider
import com.example.data.preferences.AppPreferences
import com.example.storage.ScopedStorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong

class DownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        private const val BUFFER_SIZE = 16 * 1024
        private const val MULTI_CONN_MIN_SIZE = 512 * 1024L // 512 KB
    }

    private val db = AppDatabase.getInstance(context)
    private val downloadDao = db.downloadDao()
    private val libraryDao = db.mediaLibraryDao()
    private val preferences = AppPreferences(context)
    private val storageHelper = ScopedStorageHelper(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return@withContext Result.failure()

        val entity = downloadDao.getById(downloadId) ?: return@withContext Result.failure()
        if (entity.status == DownloadStatus.PAUSED) {
            return@withContext Result.success()
        }

        val settings = preferences.settingsFlow.first()
        val notificationId = (2000 + (downloadId % 1000)).toInt()
        setForeground(createForegroundInfo(notificationId, entity.fileName, 0, -1L))

        downloadDao.update(entity.copy(status = DownloadStatus.RUNNING, errorMessage = null))

        val tempDir = File(applicationContext.filesDir, "download_parts").apply {
            if (!exists()) mkdirs()
        }
        val partFile = File(tempDir, "dl_${downloadId}_${entity.fileName}.part")

        return@withContext try {
            val probe = probeServer(entity.url)
            val totalBytes = if (probe.totalBytes > 0) probe.totalBytes else entity.totalBytes
            val connections = entity.connectionCount.coerceIn(1, 4)

            val useMultiConnection = probe.supportsRange &&
                totalBytes >= MULTI_CONN_MIN_SIZE &&
                connections > 1 &&
                !partFile.exists()

            if (useMultiConnection) {
                downloadMultiConnection(
                    downloadId = downloadId,
                    url = probe.finalUrl,
                    fileName = entity.fileName,
                    totalBytes = totalBytes,
                    connections = connections,
                    partFile = partFile,
                    notificationId = notificationId
                )
            } else {
                downloadSingleResumable(
                    downloadId = downloadId,
                    url = probe.finalUrl,
                    fileName = entity.fileName,
                    knownTotal = totalBytes,
                    supportsRange = probe.supportsRange,
                    partFile = partFile,
                    notificationId = notificationId
                )
            }

            if (isStopped) {
                val latest = downloadDao.getById(downloadId)
                if (latest != null && latest.status != DownloadStatus.PAUSED) {
                    downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED)
                }
                return@withContext Result.success()
            }

            // Export completed temp file to Scoped Storage / SAF folder
            val saved = storageHelper.saveTempFileToStorage(
                sourceFile = partFile,
                desiredName = entity.fileName,
                mimeType = entity.mimeType,
                category = entity.category,
                customFolderTreeUri = settings.saveFolderUri
            )
            partFile.delete()

            val completedEntity = (downloadDao.getById(downloadId) ?: entity).copy(
                fileName = saved.finalFileName,
                totalBytes = saved.sizeBytes,
                downloadedBytes = saved.sizeBytes,
                status = DownloadStatus.COMPLETED,
                speedBytesPerSec = 0L,
                localPath = saved.localPath,
                contentUri = saved.contentUri,
                completedAt = System.currentTimeMillis()
            )
            downloadDao.update(completedEntity)

            libraryDao.insert(
                MediaItemEntity(
                    title = saved.finalFileName.substringBeforeLast('.'),
                    fileName = saved.finalFileName,
                    filePath = saved.localPath,
                    contentUri = saved.contentUri,
                    mimeType = entity.mimeType,
                    category = entity.category,
                    sizeBytes = saved.sizeBytes
                )
            )

            showCompletedNotification(notificationId, saved.finalFileName)
            Result.success()
        } catch (e: Exception) {
            if (isStopped) {
                return@withContext Result.success()
            }
            val latest = downloadDao.getById(downloadId)
            val retries = (latest?.retryCount ?: 0) + 1
            if (settings.autoRetryEnabled && retries <= 3) {
                downloadDao.update(
                    (latest ?: entity).copy(
                        status = DownloadStatus.QUEUED,
                        retryCount = retries,
                        speedBytesPerSec = 0L,
                        errorMessage = e.message
                    )
                )
                Result.retry()
            } else {
                downloadDao.update(
                    (latest ?: entity).copy(
                        status = DownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = e.message ?: "Download failed"
                    )
                )
                Result.failure()
            }
        }
    }

    private data class ProbeResult(
        val finalUrl: String,
        val totalBytes: Long,
        val supportsRange: Boolean
    )

    private fun probeServer(url: String): ProbeResult {
        val req = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", OkHttpProvider.USER_AGENT)
            .build()
        return runCatching {
            OkHttpProvider.client.newCall(req).execute().use { resp ->
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                ProbeResult(resp.request.url.toString(), len, acceptRanges)
            }
        }.getOrDefault(ProbeResult(url, -1L, false))
    }

    private suspend fun downloadMultiConnection(
        downloadId: Long,
        url: String,
        fileName: String,
        totalBytes: Long,
        connections: Int,
        partFile: File,
        notificationId: Int
    ) = coroutineScope {
        RandomAccessFile(partFile, "rw").use { raf ->
            raf.setLength(totalBytes)
        }

        val totalDownloaded = AtomicLong(0L)
        val lastTickBytes = AtomicLong(0L)
        val lastTickTime = AtomicLong(System.currentTimeMillis())
        val chunkSize = totalBytes / connections

        val jobs = (0 until connections).map { index ->
            val start = index * chunkSize
            val end = if (index == connections - 1) totalBytes - 1 else (start + chunkSize - 1)

            async(Dispatchers.IO) {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", OkHttpProvider.USER_AGENT)
                    .header("Range", "bytes=$start-$end")
                    .build()

                OkHttpProvider.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty body")
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(start)
                        val buf = ByteArray(BUFFER_SIZE)
                        while (!isStopped) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            raf.write(buf, 0, read)
                            val currentTotal = totalDownloaded.addAndGet(read.toLong())

                            val now = System.currentTimeMillis()
                            val prevTime = lastTickTime.get()
                            val elapsed = now - prevTime
                            if (elapsed >= 650 && lastTickTime.compareAndSet(prevTime, now)) {
                                val delta = currentTotal - lastTickBytes.getAndSet(currentTotal)
                                val speed = (delta * 1000L) / elapsed.coerceAtLeast(1L)
                                val pct = ((currentTotal * 100) / totalBytes).toInt().coerceIn(0, 100)
                                downloadDao.updateProgress(downloadId, currentTotal, totalBytes, speed)
                                setForegroundAsync(createForegroundInfo(notificationId, fileName, pct, speed))
                            }
                        }
                    }
                }
            }
        }
        jobs.awaitAll()
    }

    private suspend fun downloadSingleResumable(
        downloadId: Long,
        url: String,
        fileName: String,
        knownTotal: Long,
        supportsRange: Boolean,
        partFile: File,
        notificationId: Int
    ) {
        val existingBytes = if (partFile.exists() && supportsRange) partFile.length() else 0L
        if (!supportsRange && partFile.exists()) {
            partFile.delete()
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpProvider.USER_AGENT)
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        OkHttpProvider.client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Empty body")
            val isResume = resp.code == 206 && existingBytes > 0L
            val total = if (isResume) {
                resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: knownTotal
            } else {
                body.contentLength().takeIf { it > 0 } ?: knownTotal
            }

            var downloaded = if (isResume) existingBytes else 0L
            var lastBytes = downloaded
            var lastTime = System.currentTimeMillis()

            val outStream = java.io.FileOutputStream(partFile, isResume)
            outStream.use { out ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (!isStopped) {
                        val read = inp.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        val elapsed = now - lastTime
                        if (elapsed >= 650) {
                            val speed = ((downloaded - lastBytes) * 1000L) / elapsed.coerceAtLeast(1L)
                            lastBytes = downloaded
                            lastTime = now
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else -1
                            downloadDao.updateProgress(downloadId, downloaded, total, speed)
                            setForeground(createForegroundInfo(notificationId, fileName, pct, speed))
                        }
                    }
                }
            }
        }
    }

    private fun createForegroundInfo(
        notificationId: Int,
        fileName: String,
        progressPct: Int,
        speedBps: Long
    ): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val speedText = if (speedBps > 0) " • ${formatSpeed(speedBps)}" else ""
        val contentText = if (progressPct in 0..100) "$progressPct%$speedText" else "Downloading$speedText"

        val notification = NotificationCompat.Builder(applicationContext, LombangApp.CHANNEL_DOWNLOADS)
            .setContentTitle(fileName)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPct.coerceIn(0, 100), progressPct < 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Pause", cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun showCompletedNotification(notificationId: Int, fileName: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(applicationContext, LombangApp.CHANNEL_DOWNLOADS)
            .setContentTitle(fileName)
            .setContentText("Unduhan selesai / Download complete")
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .build()
        nm.notify(notificationId + 5000, notification)
    }

    private fun formatSpeed(bps: Long): String {
        val kb = bps / 1024.0
        return if (kb >= 1024.0) {
            String.format("%.1f MB/s", kb / 1024.0)
        } else {
            String.format("%.0f KB/s", kb)
        }
    }
}
