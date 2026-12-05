package com.example.data.repository

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadEntity
import com.example.data.model.DownloadStatus
import com.example.data.network.LinkAnalyzer
import com.example.data.preferences.AppPreferences
import com.example.worker.DownloadWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class DownloadRepository(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val preferences: AppPreferences
) {
    private val workManager = WorkManager.getInstance(context)
    private val linkAnalyzer = LinkAnalyzer()

    val downloads: Flow<List<DownloadEntity>> = downloadDao.observeAll()

    suspend fun inspectUrl(url: String) = linkAnalyzer.inspectUrl(url)

    suspend fun enqueueDownload(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        connections: Int,
        wifiOnly: Boolean,
        delayMinutes: Long = 0L
    ): Long {
        val now = System.currentTimeMillis()
        val scheduledAt = if (delayMinutes > 0) now + delayMinutes * 60_000L else null
        val initialStatus = if (delayMinutes > 0) DownloadStatus.SCHEDULED else DownloadStatus.QUEUED

        val entity = DownloadEntity(
            url = url,
            fileName = fileName,
            mimeType = mimeType,
            category = LinkAnalyzer.categorize(mimeType, fileName),
            totalBytes = totalBytes,
            status = initialStatus,
            connectionCount = connections.coerceIn(1, 4),
            wifiOnly = wifiOnly,
            scheduledAtMillis = scheduledAt
        )
        val id = downloadDao.insert(entity)
        scheduleWorker(id, wifiOnly, delayMinutes)
        return id
    }

    suspend fun pauseDownload(id: Long) {
        val entity = downloadDao.getById(id) ?: return
        entity.workId?.let { runCatching { workManager.cancelWorkById(UUID.fromString(it)) } }
        workManager.cancelUniqueWork("dl_$id")
        downloadDao.update(entity.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
    }

    suspend fun resumeDownload(id: Long) {
        val entity = downloadDao.getById(id) ?: return
        downloadDao.update(entity.copy(status = DownloadStatus.QUEUED, errorMessage = null))
        scheduleWorker(id, entity.wifiOnly, 0L)
    }

    suspend fun retryDownload(id: Long) {
        val entity = downloadDao.getById(id) ?: return
        downloadDao.update(entity.copy(status = DownloadStatus.QUEUED, retryCount = 0, errorMessage = null))
        scheduleWorker(id, entity.wifiOnly, 0L)
    }

    suspend fun deleteDownload(id: Long) {
        val entity = downloadDao.getById(id)
        entity?.workId?.let { runCatching { workManager.cancelWorkById(UUID.fromString(it)) } }
        workManager.cancelUniqueWork("dl_$id")
        if (entity != null) {
            val partFile = File(File(context.filesDir, "download_parts"), "dl_${id}_${entity.fileName}.part")
            partFile.delete()
        }
        downloadDao.deleteById(id)
    }

    suspend fun clearCompleted() {
        downloadDao.clearCompleted()
    }

    private suspend fun scheduleWorker(downloadId: Long, wifiOnly: Boolean, delayMinutes: Long) {
        val settings = preferences.settingsFlow.first()
        val activeCount = downloadDao.getActiveOrQueued().count { it.id != downloadId && it.status == DownloadStatus.RUNNING }
        val extraQueueDelaySec = if (activeCount >= settings.maxParallelDownloads) 5L else 0L

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val input = Data.Builder()
            .putLong(DownloadWorker.KEY_DOWNLOAD_ID, downloadId)
            .build()

        val builder = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(constraints)
            .setInputData(input)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)

        if (delayMinutes > 0) {
            builder.setInitialDelay(delayMinutes, TimeUnit.MINUTES)
        } else if (extraQueueDelaySec > 0) {
            builder.setInitialDelay(extraQueueDelaySec, TimeUnit.SECONDS)
        }

        val request = builder.build()
        val entity = downloadDao.getById(downloadId)
        if (entity != null) {
            downloadDao.update(entity.copy(workId = request.id.toString()))
        }
        workManager.enqueueUniqueWork(
            "dl_$downloadId",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
