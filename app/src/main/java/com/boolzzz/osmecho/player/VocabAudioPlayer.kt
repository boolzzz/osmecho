package com.boolzzz.osmecho.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlinx.coroutines.flow.first
import com.boolzzz.osmecho.OsmechoApp
import com.boolzzz.osmecho.data.db.WordEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class ListenOptions(
    val word: Boolean = true, val short: Boolean = true, val full: Boolean = true,
    val example: Boolean = true, val repeats: Int = 2, val pause: Int = 1, val shuffle: Boolean = false
)

data class Listening(val group: Long, val words: List<WordEntity>, val options: ListenOptions,
    val index: Int, val loading: Boolean)

@androidx.annotation.OptIn(UnstableApi::class)
class VocabAudioPlayer(private val app: OsmechoApp, private val scope: CoroutineScope,
    private val error: (String) -> Unit) : Player.Listener {
    private var engine: ExoPlayer? = null
    private var work: Job? = null
    private val current = MutableStateFlow<Listening?>(null)
    val active = current.asStateFlow()
    private var editing = false
    private var order = intArrayOf()
    private var warmed: Pair<Int, ConcatenatingMediaSource2>? = null

    private fun shuffleFrom(p: ExoPlayer, index: Int) {
        order = (listOf(index) + (0 until p.mediaItemCount).filter { it != index }.shuffled()).toIntArray()
        restoreOrder(p)
    }

    private fun restoreOrder(p: ExoPlayer) {
        p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, System.nanoTime()))
    }

    private fun source(word: WordEntity, loading: Boolean): ConcatenatingMediaSource2.Builder {
        val item = MediaItem.Builder().setMediaId("word:" + (if (loading) "loading:" else "ready:") + word.lemma)
            .setUri(Uri.EMPTY).setMediaMetadata(MediaMetadata.Builder().setTitle(word.lemma)
                .setArtist(if (loading) "正在准备语音…" else word.shortDefEn.ifBlank { "Osmecho · 听词" }).build()).build()
        return ConcatenatingMediaSource2.Builder().setMediaItem(item).apply {
            if (!loading) useDefaultMediaSourceFactory(app)
        }
    }

    internal fun start(p: ExoPlayer, group: Long, words: List<WordEntity>, options: ListenOptions,
        index: Int, play: Boolean) {
        stop()
        if (words.isEmpty()) return
        engine = p
        val start = index.coerceIn(words.indices)
        current.value = Listening(group, words, options, start, true)
        p.setPlaybackSpeed(1f)
        p.shuffleModeEnabled = options.shuffle
        // One timeline window per word, including during synthesis. An unprepared word
        // keeps the foreground session alive and remains skippable from the lock screen.
        p.setMediaSources(words.map { source(it, true).add(SilenceMediaSource(120_000_000L)).build() }, start, 0L)
        shuffleFrom(p, start)
        p.addListener(this)
        p.prepare()
        p.playWhenReady = play
        refresh()
    }

    internal fun stop() {
        work?.cancel()
        engine?.removeListener(this)
        warmed = null
        engine = null
        current.value = null
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (!editing) refresh()
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        if (editing) return
        val p = engine ?: return
        if (shuffleModeEnabled) shuffleFrom(p, p.currentMediaItemIndex)
        refresh()
    }

    private fun refresh() {
        val p = engine ?: return
        val state = current.value ?: return
        val index = p.currentMediaItemIndex
        if (index !in state.words.indices) return
        val pending = p.currentMediaItem?.mediaId?.startsWith("word:loading:") == true
        current.value = state.copy(index = index, loading = pending, options = state.options.copy(shuffle = p.shuffleModeEnabled))
        work?.cancel()
        work = scope.launch {
            yield()
            try {
                if (pending) {
                    val ready = warmed?.takeIf { it.first == index }?.second ?: prepare(state.words[index], state.options)
                    if (ready == null) {
                        if (p.hasNextMediaItem()) p.seekToNextMediaItem() else {
                            p.pause()
                            error("没有可朗读的内容，请开启单词发音或下载词解")
                        }
                        return@launch
                    }
                    warmed = null
                    ensureActive()
                    if (engine !== p || index != p.currentMediaItemIndex) return@launch
                    editing = true
                    try {
                        p.addMediaSource(index + 1, ready)
                        p.seekTo(index + 1, 0L)
                        p.removeMediaItem(index)
                        // Inserting a source otherwise randomizes its position again, skipping words.
                        restoreOrder(p)
                        current.value = current.value?.copy(loading = false)
                    } finally { editing = false }
                }
                // Warm the next word without changing the current item or playWhenReady.
                val next = p.nextMediaItemIndex
                if (next in state.words.indices && p.getMediaItemAt(next).mediaId.startsWith("word:loading:")) {
                    val nextSource = prepare(state.words[next], state.options)
                    ensureActive()
                    if (nextSource != null) warmed = next to nextSource
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current.value?.loading == true) {
                    p.pause()
                    error("语音不可用，请检查网络、英语语音引擎或朗读选项")
                }
            }
        }
    }

    private suspend fun prepare(original: WordEntity, options: ListenOptions): ConcatenatingMediaSource2? {
        val repo = app.repository
        val settings = repo.prefs.getSettings()
        var word = repo.observeWord(original.lemma).first() ?: original
        if (!word.hasAiExplanation && (options.short || options.full) && settings.currentApiKey().isNotBlank()) {
            word = withTimeoutOrNull(9000) {
                repo.ensureWordExplanation(word.lemma, word.sampleSentence).getOrNull()
            } ?: word
        }
        if (word != original) {
            current.value?.let { session ->
                val at = session.words.indexOfFirst { it.lemma == word.lemma }
                if (at >= 0) current.value = session.copy(words = session.words.toMutableList().also { it[at] = word })
            }
        }
        if (!options.word && !(options.short && word.shortDefEn.isNotBlank()) &&
            !(options.full && word.vocabStyleBlurbEn.isNotBlank()) &&
            !(options.example && (word.aiSampleSentence.isNotBlank() || word.sampleSentence.isNotBlank()))) return null
        val builder = source(word, false)
        val key = word.lemma
        var spoken = false
        suspend fun audio(text: String, prefix: String, count: Int = 1) {
            if (text.isBlank()) return
            val path = repo.tts.queueAudio(text, settings.edgeVoice, settings.edgeRate, prefix) ?: return
            repeat(count) { builder.add(MediaItem.fromUri(Uri.fromFile(File(path))), 1500L) }
            spoken = true
        }
        if (options.word) audio(key, "word_$key", options.repeats)
        val gap = options.pause * 1_000_000L
        if (spoken) builder.add(SilenceMediaSource(gap))
        if (options.short) audio(word.shortDefEn, "short_$key")
        if (options.full) audio(word.vocabStyleBlurbEn, "exp_$key")
        if (options.example) audio(word.aiSampleSentence.ifBlank { word.sampleSentence }, "example")
        check(spoken)
        if (!options.word) builder.add(SilenceMediaSource(gap))
        return builder.build()
    }
}