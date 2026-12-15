package com.boolzzz.osmecho.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.boolzzz.osmecho.data.db.VideoEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlayerUiState(
    val currentVideoId: Long? = null,
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    val loopModeLabel: String? = null // e.g. "单句循环" or "A-B 复读"
)

class PlayerController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controller: MediaController? = null
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    val mediaPlayer: Player?
        get() = controller

    init {
        connectController()
        startPositionTicker()
    }

    private fun connectController() {
        scope.launch {
            runCatching {
                val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
                val mc = MediaController.Builder(context, token).buildAsync().await()
                controller = mc
                mc.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val dur = mc.duration.coerceAtLeast(0L)
                        _state.update {
                            it.copy(
                                isReady = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED,
                                durationMs = if (dur > 0) dur else it.durationMs
                            )
                        }
                    }

                    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                        _state.update { it.copy(playbackSpeed = playbackParameters.speed) }
                    }
                })
                _state.update { it.copy(isReady = true) }
            }
        }
    }

    private fun startPositionTicker() {
        scope.launch {
            while (isActive) {
                val mc = controller
                if (mc != null && mc.mediaItemCount > 0) {
                    val pos = mc.currentPosition.coerceAtLeast(0L)
                    val dur = mc.duration.coerceAtLeast(0L)
                    val st = _state.value

                    // Enforce A-B loop or single-sentence loop
                    if (st.loopStartMs != null && st.loopEndMs != null && st.loopEndMs > st.loopStartMs) {
                        if (pos >= st.loopEndMs) {
                            mc.seekTo(st.loopStartMs)
                        }
                    }

                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = if (dur > 0) dur else it.durationMs,
                            isPlaying = mc.isPlaying
                        )
                    }
                }
                delay(80L)
            }
        }
    }

    fun loadVideo(video: VideoEntity, autoPlay: Boolean = true) {
        scope.launch {
            if (controller == null) {
                // Retry connection if not yet connected
                runCatching {
                    val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
                    controller = MediaController.Builder(context, token).buildAsync().await()
                }
            }
            val mc = controller ?: return@launch
            if (_state.value.currentVideoId == video.id && mc.mediaItemCount > 0) {
                if (autoPlay && !mc.isPlaying) mc.play()
                return@launch
            }

            val file = File(video.mediaPath)
            if (!file.exists()) return@launch

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(video.title)
                .setArtist("Osmecho · ${video.sourcePlatform}")
            video.thumbnailPath?.let { thumb ->
                val thumbFile = File(thumb)
                if (thumbFile.exists()) {
                    metadataBuilder.setArtworkUri(Uri.fromFile(thumbFile))
                }
            }

            val item = MediaItem.Builder()
                .setMediaId(video.id.toString())
                .setUri(Uri.fromFile(file))
                .setMediaMetadata(metadataBuilder.build())
                .build()

            clearLoop()
            mc.setMediaItem(item)
            mc.prepare()
            if (video.lastPlayedPositionMs > 0L && video.lastPlayedPositionMs < (video.durationMs - 2000L)) {
                mc.seekTo(video.lastPlayedPositionMs)
            }
            mc.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            mc.playWhenReady = autoPlay

            _state.update {
                it.copy(
                    currentVideoId = video.id,
                    durationMs = video.durationMs,
                    positionMs = video.lastPlayedPositionMs
                )
            }
        }
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
        } else {
            if (mc.playbackState == Player.STATE_ENDED) {
                mc.seekTo(0L)
            }
            mc.play()
        }
    }

    fun pause() {
        controller?.pause()
    }

    fun seekTo(ms: Long) {
        val mc = controller ?: return
        val dur = mc.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        val target = ms.coerceIn(0L, dur)
        mc.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun seekBy(deltaMs: Long) {
        val pos = controller?.currentPosition ?: _state.value.positionMs
        seekTo(pos + deltaMs)
    }

    fun setSpeed(speed: Float) {
        controller?.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(playbackSpeed = speed) }
    }

    fun setSingleSentenceLoop(startMs: Long, endMs: Long) {
        val st = _state.value
        if (st.loopStartMs == startMs && st.loopEndMs == endMs && st.loopModeLabel == "单句循环") {
            clearLoop()
            return
        }
        _state.update {
            it.copy(
                loopStartMs = startMs,
                loopEndMs = endMs,
                loopModeLabel = "单句循环"
            )
        }
        seekTo(startMs)
        controller?.play()
    }

    fun markLoopA() {
        val pos = controller?.currentPosition ?: _state.value.positionMs
        _state.update {
            it.copy(
                loopStartMs = pos,
                loopEndMs = null,
                loopModeLabel = "已设 A 点，请设 B 点"
            )
        }
    }

    fun markLoopB() {
        val pos = controller?.currentPosition ?: _state.value.positionMs
        val a = _state.value.loopStartMs ?: return
        if (pos > a + 300L) {
            _state.update {
                it.copy(
                    loopEndMs = pos,
                    loopModeLabel = "A-B 复读中"
                )
            }
            seekTo(a)
            controller?.play()
        }
    }

    fun clearLoop() {
        _state.update {
            it.copy(
                loopStartMs = null,
                loopEndMs = null,
                loopModeLabel = null
            )
        }
    }
}
