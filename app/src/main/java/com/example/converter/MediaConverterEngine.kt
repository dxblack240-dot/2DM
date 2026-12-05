package com.example.converter

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.data.local.MediaItemEntity
import com.example.data.local.MediaLibraryDao
import com.example.data.model.AudioConvertFormat
import com.example.data.model.MediaCategory
import com.example.data.preferences.AppPreferences
import com.example.storage.ScopedStorageHelper
import de.sciss.jump3r.Main as Jump3rMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
class MediaConverterEngine(
    private val context: Context,
    private val mediaDao: MediaLibraryDao,
    private val storageHelper: ScopedStorageHelper,
    private val preferences: AppPreferences
) {
    suspend fun convertVideoToAudio(
        sourceUri: Uri,
        baseName: String,
        format: AudioConvertFormat,
        onProgress: (Float) -> Unit
    ): Result<MediaItemEntity> = runCatching {
        val cleanBase = baseName.substringBeforeLast('.').ifBlank { "audio_${System.currentTimeMillis()}" }
        val outputFileName = "$cleanBase.${format.extension}"
        val tempDir = File(context.cacheDir, "converter_tmp").apply { if (!exists()) mkdirs() }
        val tempOutput = File(tempDir, outputFileName)
        if (tempOutput.exists()) tempOutput.delete()

        when (format) {
            AudioConvertFormat.M4A_AAC -> {
                extractToM4aWithMedia3(sourceUri, tempOutput, onProgress)
            }
            AudioConvertFormat.MP3_192 -> {
                convertToMp3ViaPcmAndJump3r(sourceUri, tempOutput, bitrateKbps = 192, onProgress)
            }
            AudioConvertFormat.MP3_320 -> {
                convertToMp3ViaPcmAndJump3r(sourceUri, tempOutput, bitrateKbps = 320, onProgress)
            }
        }

        val mime = if (format == AudioConvertFormat.M4A_AAC) "audio/mp4" else "audio/mpeg"
        val settings = preferences.settingsFlow.first()
        val saved = withContext(Dispatchers.IO) {
            storageHelper.saveTempFileToStorage(
                sourceFile = tempOutput,
                desiredName = outputFileName,
                mimeType = mime,
                category = MediaCategory.AUDIO,
                customFolderTreeUri = settings.saveFolderUri
            )
        }
        tempOutput.delete()

        val entity = MediaItemEntity(
            title = saved.finalFileName.substringBeforeLast('.'),
            fileName = saved.finalFileName,
            filePath = saved.localPath,
            contentUri = saved.contentUri,
            mimeType = mime,
            category = MediaCategory.AUDIO,
            sizeBytes = saved.sizeBytes
        )
        val id = mediaDao.insert(entity)
        onProgress(1f)
        entity.copy(id = id)
    }

    private suspend fun extractToM4aWithMedia3(
        sourceUri: Uri,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val progressHolder = ProgressHolder()
            var finished = false

            val inputMediaItem = MediaItem.fromUri(sourceUri)
            val editedMediaItem = EditedMediaItem.Builder(inputMediaItem)
                .setRemoveVideo(true)
                .build()

            val transformer = Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        finished = true
                        onProgress(1f)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        finished = true
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })
                .build()

            transformer.start(editedMediaItem, outputFile.absolutePath)

            val poller = object : Runnable {
                override fun run() {
                    if (finished || !cont.isActive) return
                    val state = transformer.getProgress(progressHolder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress((progressHolder.progress / 100f).coerceIn(0f, 0.99f))
                    }
                    handler.postDelayed(this, 250)
                }
            }
            handler.post(poller)

            cont.invokeOnCancellation {
                finished = true
                handler.removeCallbacks(poller)
                transformer.cancel()
            }
        }
    }

    private suspend fun convertToMp3ViaPcmAndJump3r(
        sourceUri: Uri,
        outputMp3: File,
        bitrateKbps: Int,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val wavFile = File(context.cacheDir, "tmp_${System.currentTimeMillis()}.wav")
        try {
            decodeAudioToWav(sourceUri, wavFile) { p ->
                onProgress(p * 0.6f)
            }
            onProgress(0.65f)
            val args = arrayOf(
                "-b", bitrateKbps.toString(),
                "-q", "2",
                wavFile.absolutePath,
                outputMp3.absolutePath
            )
            Jump3rMain().run(args)
            if (!outputMp3.exists() || outputMp3.length() == 0L) {
                throw IllegalStateException("MP3 encoding produced empty output")
            }
            onProgress(0.98f)
        } finally {
            wavFile.delete()
        }
    }

    private fun decodeAudioToWav(
        sourceUri: Uri,
        wavFile: File,
        onProgress: (Float) -> Unit
    ) {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, sourceUri, null)

        var audioTrackIdx = -1
        var audioFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                audioTrackIdx = i
                audioFormat = fmt
                break
            }
        }

        val format = audioFormat ?: throw IllegalStateException("No audio track found in file")
        extractor.selectTrack(audioTrackIdx)

        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
        } else {
            1L
        }
        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val pcmOut = ByteArrayOutputStream()
        RandomAccessFile(wavFile, "rw").use { raf ->
            // Placeholder 44-byte WAV header
            raf.write(ByteArray(44))

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            if (durationUs > 1L) {
                                onProgress((pts.toFloat() / durationUs).coerceIn(0f, 1f))
                            }
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val chunk = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.get(chunk)
                            raf.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val totalAudioLen = (raf.length() - 44L).coerceAtLeast(0L)
            raf.seek(0L)
            raf.write(buildWavHeader(totalAudioLen, sampleRate, channelCount, 16))
        }

        pcmOut.close()
        codec.stop()
        codec.release()
        extractor.release()
    }

    private fun buildWavHeader(
        pcmDataLen: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val totalDataLen = pcmDataLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * bitsPerSample / 8).toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (pcmDataLen and 0xff).toByte()
        header[41] = ((pcmDataLen shr 8) and 0xff).toByte()
        header[42] = ((pcmDataLen shr 16) and 0xff).toByte()
        header[43] = ((pcmDataLen shr 24) and 0xff).toByte()
        return header
    }
}
