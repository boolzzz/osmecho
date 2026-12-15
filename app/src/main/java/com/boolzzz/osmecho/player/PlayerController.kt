package com.boolzzz.osmecho.player

import android.content.ComponentName
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.boolzzz.osmecho.OsmechoApp
import com.boolzzz.osmecho.data.db.WordEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class PlaybackRange(val start: Long, val end: Long? = null, val count: Int = 0,
    val round: Int = 1, val sentence: Boolean = false, val sentenceStart: Long? = null)
data class PlayerUiState(
    val currentVideoId: Long? = null, val isPlaying: Boolean = false,
    val durationMs: Long = 0, val playbackSpeed: Float = 1f,
    val loop: PlaybackRange? = null, val error: String? = null,
    val shuffle: Boolean = false, val ended: Boolean = false, val clipRequest: Long = 0
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerController(private val app: OsmechoApp) : Player.Listener {
    private val repo get() = app.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = Mutex()
    private var session: MediaController? = null
    private var player: ExoPlayer? = null
    val mediaPlayer: Player? get() = player
    private val ui = MutableStateFlow(PlayerUiState())
    val state = ui.asStateFlow()
    private val clock = MutableStateFlow(0L)
    val position = clock.asStateFlow()
    val vocab = VocabAudioPlayer(app, scope, ::fail)
    private var request: Job? = null
    private var retryAction: (() -> Unit)? = null
    fun retry() { retryAction?.invoke() ?: dismissError() }
    private var counted: Long? = null
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var timer: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            for (write in writes) runCatching { write() }.onFailure {
                ui.update { it.copy(error = "无法保存播放进度，请检查存储空间") }
            }
        }
        scope.launch {
            while (isActive) {
                val p = player
                val range = ui.value.loop
                if (p != null && p.isPlaying && p.videoId() != null) {
                    clock.value = p.currentPosition
                    if (range?.end != null && p.currentPosition >= range.end) finishRange(p, range)
                }
                delay(when {
                    p?.isPlaying != true -> 250L
                    range?.end != null -> 24L
                    else -> 110L
                })
            }
        }
    }

    private fun fail(message: String) { ui.update { it.copy(error = message) } }
    fun dismissError() { ui.update { it.copy(error = null) } }
    private fun Player.videoId() = currentMediaItem?.mediaId?.toLongOrNull()

    // The service owns the engine. The session connection keeps it bound while the UI is alive.
    internal fun attach(engine: ExoPlayer) {
        player = engine
        engine.addListener(this)
    }

    internal fun detach(engine: ExoPlayer) {
        if (player !== engine) return
        save(engine)
        timer?.cancel()
        engine.removeListener(this)
        vocab.stop()
        player = null
        counted = null
        ui.update { it.copy(isPlaying = false, loop = null) }
    }

    private suspend fun connected(): ExoPlayer = connection.withLock {
        if (session?.isConnected != true || player == null) {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            session = MediaController.Builder(app, token).setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (session !== controller) return
                    session = null
                    fail("播放服务已断开，请重新连接")
                }
            }).buildAsync().await()
        }
        checkNotNull(player)
    }

    private fun save(p: Player) {
        val id = p.videoId() ?: return
        val pos = p.currentPosition.coerceAtLeast(0)
        writes.trySend { repo.updatePlaybackPosition(id, pos) }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val oldId = oldPosition.mediaItem?.mediaId?.toLongOrNull()
        if (oldId != null && oldPosition.mediaItem != newPosition.mediaItem) {
            writes.trySend { repo.updatePlaybackPosition(oldId, oldPosition.positionMs.coerceAtLeast(0)) }
        }
        clock.value = newPosition.positionMs.coerceAtLeast(0)
        if (reason == Player.DISCONTINUITY_REASON_SEEK) player?.takeUnless { it.playWhenReady }?.let(::save)
        val range = ui.value.loop ?: return
        if (reason == Player.DISCONTINUITY_REASON_SEEK && range.end != null &&
            newPosition.positionMs !in range.start until range.end) clearLoop()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) player?.let(::save)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        val p = player ?: return
        timer?.cancel()
        if (!isPlaying) {
            if (p.playWhenReady) save(p)
            return
        }
        val id = p.videoId() ?: return
        if (counted != id) {
            counted = id
            writes.trySend { repo.incrementPlayCount(id) }
            writes.trySend { repo.prefs.recordVideo(id) }
        }
        timer = scope.launch {
            while (isActive) {
                delay(6000)
                if (p.isPlaying && p.videoId() == id) save(p)
            }
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val id = player.videoId()
        val ended = player.playbackState == Player.STATE_ENDED
        ui.update { it.copy(isPlaying = player.playWhenReady && !ended && player.playerError == null,
            durationMs = player.duration.takeIf { ms -> ms > 0 } ?: it.durationMs,
            playbackSpeed = player.playbackParameters.speed, shuffle = player.shuffleModeEnabled, ended = ended) }
        if (id != null) clock.value = player.currentPosition.coerceAtLeast(0)
        if (ended && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
            save(player)
            val range = ui.value.loop
            if (range?.end != null) finishRange(player, range) else counted = null
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        fail("播放失败，请检查本地文件或重新下载（${error.errorCodeName}）")
    }

    private fun runPlayback(action: suspend (ExoPlayer) -> Unit) {
        retryAction = { runPlayback(action) }
        request?.cancel()
        repo.tts.stopSpeaking()
        dismissError()
        request = scope.launch {
            try {
                action(connected())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail("无法打开媒体，请重新连接或检查文件")
            }
        }
    }

    fun jumpToVideoClip(videoId: Long, startMs: Long) = openVideo(videoId, startMs)

    fun openVideo(videoId: Long, startMs: Long? = null) = runPlayback { p ->
        val video = repo.observeVideo(videoId).first()
        if (video == null || !File(video.mediaPath).isFile) {
            fail("媒体尚未就绪或文件已丢失，请重新导入")
            return@runPlayback
        }
        val end = startMs?.let { start ->
            repo.cueEnd(videoId, start)
        }
        vocab.stop()
        p.shuffleModeEnabled = false
        p.repeatMode = Player.REPEAT_MODE_OFF
        clearLoop()
        if (p.videoId() != videoId || p.playerError != null) {
            if (p.playWhenReady) p.pause() else save(p)
            counted = null
            val meta = MediaMetadata.Builder().setTitle(video.title).setArtist("Osmecho · ${video.sourcePlatform}")
            video.thumbnailPath?.let { File(it) }?.takeIf { it.isFile }?.let { meta.setArtworkUri(Uri.fromFile(it)) }
            val item = MediaItem.Builder().setMediaId(videoId.toString()).setMediaMetadata(meta.build())
                .setUri(Uri.fromFile(File(video.mediaPath))).build()
            val resume = video.lastPlayedPositionMs.takeIf { video.durationMs <= 0 || it < video.durationMs - 500 } ?: 0
            p.setMediaItem(item, startMs ?: resume)
            p.prepare()
        } else if (startMs != null || p.playbackState == Player.STATE_ENDED) p.seekTo(startMs ?: 0)
        ui.update { it.copy(currentVideoId = videoId, durationMs = p.duration.takeIf { ms -> ms > 0 } ?: video.durationMs,
            clipRequest = if (startMs == null) it.clipRequest else it.clipRequest + 1,
            loop = if (startMs != null && end != null && end > startMs) PlaybackRange(startMs, end + 100, 1, sentence = true) else null) }
        clock.value = p.currentPosition.coerceAtLeast(0)
        p.play()
    }

    fun listen(group: Long, words: List<WordEntity>, options: ListenOptions, index: Int = 0, play: Boolean = true) =
        runPlayback { p ->
            if (p.playWhenReady) p.pause() else save(p)
            counted = null
            ui.value = PlayerUiState()
            vocab.start(p, group, words, options, index, play)
        }

    fun togglePlayPause() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekToDefaultPosition(0)
            p.play()
        } else if (p.playWhenReady) p.pause() else p.play()
    }

    fun resumeIfCurrent(id: Long) { player?.takeIf { it.videoId() == id }?.play() }
    fun pause() { player?.pause() }
    fun seekTo(ms: Long) {
        val p = player ?: return
        val target = ms.coerceIn(0L, p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        val r = ui.value.loop
        if (r?.end != null && target !in r.start until r.end) clearLoop()
        p.seekTo(target)
        clock.value = target
    }
    fun seekBy(delta: Long) = seekTo((player?.currentPosition ?: 0L) + delta)
    fun setSpeed(speed: Float) { player?.setPlaybackSpeed(speed) }
    fun clearLoop() { ui.update { it.copy(loop = null) } }

    private fun finishRange(p: Player, range: PlaybackRange) {
        if (range.count > 0 && range.round >= range.count) {
            clearLoop()
            p.pause()
        } else {
            ui.update { it.copy(loop = range.copy(round = range.round + 1)) }
            p.seekTo(range.start)
            p.play()
        }
    }

    fun repeatLine(start: Long, end: Long, count: Int) {
        val from = (start - 100).coerceAtLeast(0)
        ui.update { it.copy(loop = PlaybackRange(from, end + 120, count, sentence = true, sentenceStart = start)) }
        seekTo(from)
        player?.play()
    }

    fun markAB() {
        val a = ui.value.loop
        val pos = player?.currentPosition ?: return
        when {
            a == null -> ui.update { it.copy(loop = PlaybackRange(pos)) }
            a.end != null -> clearLoop()
            pos <= a.start + 250 -> fail("B 点需在 A 点之后至少 0.25 秒")
            else -> {
                ui.update { it.copy(loop = a.copy(end = pos)) }
                seekTo(a.start)
                player?.play()
            }
        }
    }
}
