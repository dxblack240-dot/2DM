package com.example.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.local.MediaItemEntity
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val queue: List<MediaItemEntity> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffleEnabled: Boolean = false,
    val sleepTimerRemainingSec: Int = 0,
    val subtitleEnabled: Boolean = true,
    val backgroundPlayback: Boolean = true
) {
    val currentItem: MediaItemEntity? get() = queue.getOrNull(currentIndex)
}

@UnstableApi
class PlayerManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var sleepTimerJob: Job? = null
    private var progressJob: Job? = null

    private var pendingQueue: List<MediaItemEntity>? = null
    private var pendingStartIndex: Int = 0
    private var isConnecting: Boolean = false

    fun getPlayer(): Player? = controller

    private fun connectController() {
        if (isConnecting || controller != null) return
        isConnecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            isConnecting = false
            runCatching {
                val ctrl = future.get()
                controller = ctrl
                attachListener(ctrl)
                pendingQueue?.let { q ->
                    playQueueInternal(ctrl, q, pendingStartIndex)
                    pendingQueue = null
                }
            }
        }, MoreExecutors.directExecutor())
    }

    private fun attachListener(ctrl: MediaController) {
        ctrl.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                _state.update {
                    it.copy(
                        currentIndex = ctrl.currentMediaItemIndex,
                        durationMs = ctrl.duration.coerceAtLeast(0L)
                    )
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update {
                    it.copy(
                        durationMs = ctrl.duration.coerceAtLeast(0L),
                        currentIndex = ctrl.currentMediaItemIndex
                    )
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _state.update { it.copy(repeatMode = repeatMode) }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
            }
        })

        progressJob?.cancel()
        progressJob = scope.launch {
            while (true) {
                controller?.let { c ->
                    _state.update {
                        it.copy(
                            positionMs = c.currentPosition.coerceAtLeast(0L),
                            durationMs = c.duration.coerceAtLeast(0L),
                            isPlaying = c.isPlaying
                        )
                    }
                }
                delay(400L)
            }
        }
    }

    fun playSingle(item: MediaItemEntity, fullList: List<MediaItemEntity> = listOf(item)) {
        val startIndex = fullList.indexOfFirst { it.id == item.id }.takeIf { it >= 0 } ?: 0
        val queue = if (fullList.isEmpty()) listOf(item) else fullList
        playQueue(queue, startIndex)
    }

    fun playQueue(items: List<MediaItemEntity>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val idx = startIndex.coerceIn(0, items.lastIndex)
        _state.update { it.copy(queue = items, currentIndex = idx) }
        val ctrl = controller
        if (ctrl == null) {
            pendingQueue = items
            pendingStartIndex = idx
            connectController()
        } else {
            playQueueInternal(ctrl, items, idx)
        }
    }

    private fun playQueueInternal(ctrl: MediaController, items: List<MediaItemEntity>, startIndex: Int) {
        val mediaItems = items.map { toMediaItem(it) }
        ctrl.setMediaItems(mediaItems, startIndex, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    private fun toMediaItem(item: MediaItemEntity): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(item.id.toString())
            .setUri(Uri.parse(item.contentUri))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setSubtitle(item.fileName)
                    .build()
            )

        if (!item.subtitleUri.isNullOrBlank()) {
            val subUri = Uri.parse(item.subtitleUri)
            val subMime = if (item.subtitleUri.endsWith(".vtt", ignoreCase = true)) {
                MimeTypes.TEXT_VTT
            } else {
                MimeTypes.APPLICATION_SUBRIP
            }
            val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(subMime)
                .setLanguage("id")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subConfig))
        }
        return builder.build()
    }

    fun attachSubtitleToCurrent(subtitleUri: Uri) {
        val current = _state.value.currentItem ?: return
        val updated = current.copy(subtitleUri = subtitleUri.toString())
        val newQueue = _state.value.queue.toMutableList()
        val idx = _state.value.currentIndex
        if (idx in newQueue.indices) {
            newQueue[idx] = updated
            val pos = controller?.currentPosition ?: 0L
            _state.update { it.copy(queue = newQueue, subtitleEnabled = true) }
            controller?.let { ctrl ->
                ctrl.setMediaItems(newQueue.map { toMediaItem(it) }, idx, pos)
                ctrl.prepare()
                ctrl.play()
            }
        }
    }

    fun togglePlayPause() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
    }

    fun skipNext() {
        controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    }

    fun skipPrevious() {
        controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
    }

    fun selectQueueIndex(index: Int) {
        controller?.seekToDefaultPosition(index)
    }

    fun setPlaybackSpeed(speed: Float) {
        controller?.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(playbackSpeed = speed) }
    }

    fun toggleRepeatMode() {
        val ctrl = controller ?: return
        val nextMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        ctrl.repeatMode = nextMode
    }

    fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    fun toggleSubtitle() {
        val ctrl = controller ?: return
        val next = !_state.value.subtitleEnabled
        ctrl.trackSelectionParameters = ctrl.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !next)
            .build()
        _state.update { it.copy(subtitleEnabled = next) }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingSec = 0) }
            return
        }
        val totalSec = minutes * 60
        _state.update { it.copy(sleepTimerRemainingSec = totalSec) }
        sleepTimerJob = scope.launch {
            var remaining = totalSec
            while (remaining > 0) {
                delay(1000L)
                remaining--
                _state.update { it.copy(sleepTimerRemainingSec = remaining) }
            }
            controller?.pause()
        }
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        _state.update { it.copy(backgroundPlayback = enabled) }
    }

    fun onAppBackgrounded(isInPip: Boolean) {
        if (!isInPip && !_state.value.backgroundPlayback) {
            controller?.pause()
        }
    }

    fun release() {
        sleepTimerJob?.cancel()
        progressJob?.cancel()
        controller?.release()
        controller = null
    }
}
