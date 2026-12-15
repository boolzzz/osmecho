package com.boolzzz.osmecho.data.repo

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PackProgress(
    val total: Int, val definitions: Int = 0, val words: Int = 0, val readings: Int = 0,
    val running: Boolean = true, val message: String = "后台下载中"
)

class StudyPacks(private val scope: CoroutineScope, private val repo: OsmechoRepository) {
    private val tasks = mutableMapOf<String, Job>()
    private val state = MutableStateFlow<Map<String, PackProgress>>(emptyMap())
    val progress = state.asStateFlow()

    fun dismiss(id: String) { state.update { it - id } }
    @Synchronized fun cancel(id: String) { tasks[id]?.cancel() }

    @Synchronized fun start(id: String, contexts: Map<String, String>) {
        if (id in tasks || contexts.isEmpty()) return
        var p = PackProgress(contexts.size)
        fun publish(next: PackProgress) {
            p = next
            state.update { it + (id to next) }
        }
        publish(p)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = repo.downloadOfflineStudyPack(contexts.keys.toList(), contexts) { step ->
                publish(when (step.stage) {
                    "发音" -> p.copy(words = step.completed)
                    "朗读" -> p.copy(readings = step.completed)
                    else -> p.copy(definitions = step.completed)
                })
            }
            publish(p.copy(running = false, message = result.exceptionOrNull()?.message ?: "已下载，可离线学习"))
        }
        tasks[id] = job
        job.invokeOnCompletion { cause ->
            synchronized(this) {
                if (cause != null) publish(p.copy(running = false, message = "已停止，已下载内容保留"))
                tasks.remove(id)
            }
        }
        job.start()
    }
}