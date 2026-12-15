package com.boolzzz.osmecho.data.repo

import android.net.Uri
import com.boolzzz.osmecho.data.db.*
import com.boolzzz.osmecho.network.ai.AiError
import com.boolzzz.osmecho.network.ai.resultOf
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The video row is the durable task. A blank path denotes an unplayable download.
 * The screen subscribes to progress only for its own lifetime.
 */
internal class ImportTaskManager(
    private val scope: CoroutineScope,
    private val db: OsmechoDatabase,
    private val repo: OsmechoRepository
) {
    private class Task(val result: Deferred<Result<Long>>, val progress: MutableStateFlow<String?>)
    private val slots = Semaphore(2)
    private val active = mutableMapOf<Long, Task>()
    private val videos = db.videoDao()
    private val media = repo.ingestion

    fun recover() {
        scope.launch {
            videos.interruptedImports().forEach { start(it.id) }
        }
    }

    internal suspend fun enqueue(video: VideoEntity, onProgress: (String) -> Unit): Result<Long> = resultOf {
        val task = scope.async {
            if (video.sourcePlatform == "Local") {
                media.retainReadPermission(Uri.parse(video.sourceUrl))
                video.subtitleSourceUri?.let { media.retainReadPermission(Uri.parse(it)) }
            }
            start(videos.insertVideo(video))
        }.await()
        observe(task, onProgress).getOrThrow()
    }

    suspend fun retry(id: Long, onProgress: (String) -> Unit) = observe(start(id), onProgress)

    private suspend fun observe(task: Task, onProgress: (String) -> Unit): Result<Long> = coroutineScope {
        val listener = launch { task.progress.filterNotNull().collect { onProgress(it) } }
        try {
            task.result.await()
        } finally {
            listener.cancel()
        }
    }

    private fun start(id: Long): Task = synchronized(active) {
        active[id]?.let { return@synchronized it }
        val progress = MutableStateFlow<String?>(null)
        val work = scope.async(start = CoroutineStart.LAZY) {
            val outcome = resultOf {
                slots.withPermit { process(id) { progress.value = it } }
                id
            }
            outcome.exceptionOrNull()?.let { error ->
                val video = videos.getVideo(id) ?: return@let
                val failed = video.mediaPath.isBlank()
                val message = when {
                    error is AiError -> error.kind.description
                    failed -> "媒体导入失败，请检查链接、本地授权或更新 yt-dlp 后重试"
                    error is IllegalStateException -> error.message?.take(180) ?: "字幕处理失败，可稍后重试"
                    else -> "字幕处理失败，请检查字幕文件与服务配置后重试"
                }
                videos.stage(id, if (failed) ImportStage.FAILED else ImportStage.PARTIAL, message)
                return@async Result.failure<Long>(IllegalStateException(message))
            }
            outcome
        }
        val task = Task(work, progress)
        active[id] = task
        work.invokeOnCompletion { synchronized(active) { active.remove(id, task) } }
        work.start()
        task
    }

    internal suspend fun delete(id: Long) = scope.async {
        deleteAndClean(id)
    }.await()

    private suspend fun deleteAndClean(id: Long) {
        synchronized(active) { active[id] }?.result?.cancelAndJoin()
        val video = videos.getVideo(id) ?: return
        videos.deleteVideo(video)
        withContext(Dispatchers.IO) {
            media.deleteMediaBundle(id, video.mediaPath)
            releaseLocalGrants(video)
        }
    }

    private fun releaseLocalGrants(video: VideoEntity) {
        if (video.sourcePlatform != "Local") return
        media.releaseReadPermission(Uri.parse(video.sourceUrl))
        video.subtitleSourceUri?.let { media.releaseReadPermission(Uri.parse(it)) }
    }

    private suspend fun process(id: Long, report: (String) -> Unit) {
        suspend fun stage(stage: String, message: String) {
            check(videos.stage(id, stage, message) == 1) { "导入任务已删除" }
            report(message)
        }
        val video = videos.getVideo(id) ?: error("导入任务不存在")
        if (video.importStage == ImportStage.READY) return
        var path = video.mediaPath
        if (path.isBlank()) {
            stage(ImportStage.DOWNLOADING, "正在导入媒体")
            val bundle = if (video.sourcePlatform == "Local") {
                media.importLocalMedia(id, Uri.parse(video.sourceUrl), report)
            } else media.downloadFromUrl(id, video.sourceUrl, video.isVideo, report)
            val saved = bundle.getOrThrow()
            path = saved.mediaFile.absolutePath
            check(videos.attachMedia(id, path, saved.title, saved.isVideo, saved.durationMs,
                saved.thumbnailFile?.absolutePath) == 1)
        }
        check(java.io.File(path).isFile) { "本地媒体已丢失，请重新导入" }
        // A committed subtitle set already has its matching vocabulary. Resume at translation.
        if (db.subtitleDao().getSubtitles(id).isEmpty()) {
            stage(ImportStage.SUBTITLES, "媒体已可播放，正在解析字幕")
            val captions = media.subtitles(path, video.subtitleSourceUri).ifEmpty {
                stage(ImportStage.TRANSCRIBING, "媒体已可播放，正在转写")
                repo.transcriber.transcribeAudio(repo.prefs.getSettings(), java.io.File(path), report)
            }
            stage(ImportStage.ANALYZING, "正在分析词频和语境")
            repo.saveSubtitlesAndAnalyzeWords(id, captions)
        }
        releaseLocalGrants(video)
        val settings = repo.prefs.getSettings()
        if (settings.autoTranslateOnImport && db.subtitleDao().getSubtitles(id).any { it.textZh.isBlank() }) {
            stage(ImportStage.TRANSLATING, "正在翻译字幕")
            repo.translateMissing(id, settings)
        }
        stage(ImportStage.READY, "")
    }
}
