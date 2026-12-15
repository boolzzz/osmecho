package com.boolzzz.osmecho.data.repo

import android.net.Uri
import androidx.room.withTransaction
import com.boolzzz.osmecho.data.db.*
import com.boolzzz.osmecho.data.prefs.AppPreferences
import com.boolzzz.osmecho.data.prefs.AppSettings
import com.boolzzz.osmecho.domain.TextAnalyzer
import com.boolzzz.osmecho.domain.VocabTagCatalog
import com.boolzzz.osmecho.network.EdgeTtsService
import com.boolzzz.osmecho.network.MediaIngestionService
import com.boolzzz.osmecho.network.TranscriptSegment
import com.boolzzz.osmecho.network.ai.*
import com.boolzzz.osmecho.network.asr.AudioTranscriber
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val words: List<WordEntity> = emptyList(),
    val groups: List<WordGroupEntity> = emptyList(),
    val crossRefs: List<GroupWordCrossRef> = emptyList()
)

class OsmechoRepository(
    private val db: OsmechoDatabase,
    val prefs: AppPreferences,
    val llm: AiGateway,
    val transcriber: AudioTranscriber,
    appScope: CoroutineScope,
    val tts: EdgeTtsService,
    val ingestion: MediaIngestionService,
    val catalog: VocabTagCatalog
) {
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    val videosFlow: Flow<List<VideoWithStats>> = db.videoDao().observeVideosWithStats()
    val groupsFlow: Flow<List<GroupWithCount>> = db.wordGroupDao().observeGroupsWithCount()
    val allWordsFlow: Flow<List<WordEntity>> = db.wordDao().observeAllWords()

    fun observeVideo(videoId: Long): Flow<VideoEntity?> = db.videoDao().observeVideo(videoId)
    suspend fun cueEnd(videoId: Long, start: Long) = db.subtitleDao().cueEnd(videoId, start)
    fun observeSubtitles(videoId: Long): Flow<List<SubtitleLineEntity>> = db.subtitleDao().observeSubtitles(videoId)
    fun observeVideoWords(videoId: Long): Flow<List<VideoWordItem>> = db.wordDao().observeVideoWords(videoId)
    fun observeWord(lemma: String): Flow<WordEntity?> = db.wordDao().observeWord(lemma)
    fun observeWordsInGroup(groupId: Long): Flow<List<WordEntity>> = db.wordGroupDao().observeWordsInGroup(groupId)
    fun observeGroupIdsForWord(lemma: String): Flow<List<Long>> = db.wordGroupDao().observeGroupIdsForWord(lemma)

    suspend fun ensureDefaultGroup(): Unit = db.withTransaction {
        val groups = db.wordGroupDao().getAllGroups()
        if (groups.isEmpty()) {
            db.wordGroupDao().insertGroup(
                WordGroupEntity(
                    name = "默认生词本",
                    description = "从视频中收集的高频新词"
                )
            )
        }
    }

    fun observeWordOccurrences(lemma: String): Flow<List<WordContextOccurrence>> =
        lemma.trim().lowercase().let { key ->
            // Function words can be tapped even though they are excluded from the frequency list.
            if (TextAnalyzer.isStopWord(key)) return@let db.subtitleDao().allCues().distinctUntilChanged()
                .map { cues -> cues.filter { cue ->
                    TextAnalyzer.tokenizeLineForClickableWords(cue.firstContextSentence).any { it.lemma == key }
                } }.flowOn(Dispatchers.Default)
            combine(db.wordDao().observeWordOccurrences(key).distinctUntilChanged(),
                db.subtitleDao().contextLines(key).distinctUntilChanged()) { videos, lines ->
                val byVideo = lines.groupBy { it.videoId }
                videos.flatMap { video ->
                    byVideo[video.videoId].orEmpty().filter { line ->
                        TextAnalyzer.tokenizeLineForClickableWords(line.textEn).any { it.lemma == key }
                    }.map { line -> video.copy(firstStartMs = line.startMs, firstContextSentence = line.textEn) }
                        .ifEmpty { listOf(video) }
                }
            }.flowOn(Dispatchers.Default)
        }

    val packs = StudyPacks(appScope, this)

    internal val imports = ImportTaskManager(appScope, db, this)

    suspend fun importFromUrl(
        rawUrlInput: String, saveAsVideo: Boolean, onProgress: (String) -> Unit = {}
    ): Result<Long> {
        val url = ingestion.extractFirstUrl(rawUrlInput)
            ?: return Result.failure(IllegalArgumentException("未检测到有效链接"))
        if (!url.startsWith("https://", true)) return Result.failure(IllegalArgumentException("请使用 HTTPS 链接"))
        val platform = ingestion.detectPlatform(url)
        return imports.enqueue(VideoEntity(title = "$platform 媒体", sourceUrl = url,
            sourcePlatform = platform, mediaPath = "", isVideo = saveAsVideo,
            importStage = ImportStage.DOWNLOADING), onProgress)
    }

    suspend fun importFromLocal(
        mediaUri: Uri, subtitleUri: Uri?, onProgress: (String) -> Unit = {}
    ): Result<Long> = imports.enqueue(VideoEntity(title = "本地媒体", sourceUrl = mediaUri.toString(),
        sourcePlatform = "Local", mediaPath = "", isVideo = false, subtitleSourceUri = subtitleUri?.toString(),
        importStage = ImportStage.DOWNLOADING), onProgress)

    suspend fun retryImport(videoId: Long, onProgress: (String) -> Unit = {}): Result<Long> =
        imports.retry(videoId, onProgress)

    suspend fun saveSubtitlesAndAnalyzeWords(videoId: Long, segments: List<TranscriptSegment>) =
        withContext(Dispatchers.Default) {
            require(segments.isNotEmpty()) { "不能使用空字幕覆盖原记录" }
            val lines = segments.mapIndexed { index, seg ->
                SubtitleLineEntity(videoId = videoId, indexInVideo = index, startMs = seg.startMs,
                    endMs = seg.endMs, textEn = seg.textEn, textZh = seg.textZh)
            }
            replaceVocabulary(videoId, lines, replaceSubtitles = true)
        }

    suspend fun reextractVocabulary(videoId: Long): Result<Int> = resultOf {
        editableVideo(videoId)
        val lines = db.subtitleDao().getSubtitles(videoId)
        require(lines.isNotEmpty()) { "该视频暂无英文字幕" }
        replaceVocabulary(videoId, lines, replaceSubtitles = false)
    }

    private suspend fun replaceVocabulary(videoId: Long, lines: List<SubtitleLineEntity>, replaceSubtitles: Boolean) =
        withContext(Dispatchers.Default) {
            val analyzed = TextAnalyzer.analyzeSentences(lines.map { it.textEn }, catalog)
            val words = analyzed.map { WordEntity(lemma = it.lemma, sampleSentence = it.firstContextSentence) }
            val links = analyzed.map {
                VideoWordEntity(videoId, it.lemma, it.frequency, it.firstContextSentence,
                    lines[it.firstLineIndex].startMs)
            }
            db.withTransaction {
                if (replaceSubtitles) {
                    db.subtitleDao().deleteForVideo(videoId)
                    db.subtitleDao().insertAll(lines)
                }
                db.wordDao().insertAllIgnore(words)
                db.wordDao().deleteVideoWords(videoId)
                db.wordDao().insertVideoWords(links)
                db.videoDao().updateTokenCount(videoId, links.sumOf { it.frequency })
            }
            links.size
        }

    internal suspend fun translateMissing(videoId: Long, settings: AppSettings): Int {
        val subs = db.subtitleDao().getSubtitles(videoId)
        require(subs.isNotEmpty()) { "该视频暂无英文字幕" }
        val pending = subs.filter { it.textZh.isBlank() }
        for (batch in pending.chunked(AiGateway.SUBTITLE_BATCH_SIZE)) {
            val translations = llm.translateSubtitlesBatch(settings, batch.map { SubtitleRequest(it.id, it.textEn) })
            db.withTransaction {
                batch.forEach { db.subtitleDao().updateTranslation(it.id, translations.getValue(it.id)) }
            }
        }
        return pending.size
    }

    private suspend fun editableVideo(videoId: Long): VideoEntity {
        val video = db.videoDao().getVideo(videoId) ?: error("未找到视频")
        check(video.importStage == ImportStage.READY || video.importStage == ImportStage.PARTIAL) {
            "后台正在处理该视频，请稍后重试"
        }
        return video
    }

    suspend fun translateVideoSubtitles(videoId: Long): Result<Int> = resultOf {
        editableVideo(videoId)
        translateMissing(videoId, prefs.getSettings()).also {
            db.videoDao().completePartial(videoId)
        }
    }

    suspend fun transcribeExistingVideo(videoId: Long): Result<Int> = resultOf {
        val video = editableVideo(videoId)
        val segments = transcriber.transcribeAudio(prefs.getSettings(), File(video.mediaPath))
        saveSubtitlesAndAnalyzeWords(videoId, segments)
        db.videoDao().completePartial(videoId)
        segments.size
    }

    private fun normalized(lemmas: List<String>) =
        lemmas.map { it.lowercase().trim() }.filter { it.isNotBlank() }.distinct()

    // Single and batch requests take the same locks in a fixed order. Recheck Room
    // after waiting so overlapping callers reuse completed explanations.
    private val wordLocks = Array(128) { Mutex() }

    private suspend fun explainBatch(
        lemmas: List<String>, contexts: Map<String, String>, force: Boolean = false
    ): Int {
        val locks = lemmas.map { it.hashCode() and 127 }.distinct().sorted().map { wordLocks[it] }
        var acquired = 0
        try {
            for (lock in locks) {
                lock.lock()
                acquired++
            }
            val requests = lemmas.mapNotNull { lemma ->
                val word = db.wordDao().getWord(lemma)
                if (!force && word?.hasAiExplanation == true) null
                else WordRequest(lemma, lemma, contexts[lemma].orEmpty().ifBlank { word?.sampleSentence.orEmpty() })
            }
            if (requests.isEmpty()) return 0
            val results = llm.explainWordsBatch(prefs.getSettings(), requests)
            db.withTransaction {
                requests.forEach { request ->
                    val dto = results.getValue(request.id)
                    db.wordDao().insertIgnore(WordEntity(lemma = request.lemma, sampleSentence = request.context))
                    db.wordDao().updateWordExplanation(request.lemma, dto.phonetic, dto.shortDefEn,
                        dto.vocabStyleBlurbEn, dto.usageNotesEn, dto.meaningZh, dto.partOfSpeech,
                        dto.aiSampleSentence, System.currentTimeMillis())
                }
            }
            return requests.size
        } finally {
            for (i in acquired - 1 downTo 0) locks[i].unlock()
        }
    }

    suspend fun ensureWordExplanation(
        lemma: String, contextSentence: String = "", forceRegenerate: Boolean = false
    ): Result<WordEntity> = resultOf {
        val key = lemma.lowercase().trim()
        require(key.isNotBlank())
        explainBatch(listOf(key), mapOf(key to contextSentence), forceRegenerate)
        checkNotNull(db.wordDao().getWord(key))
    }

    suspend fun generateBatchExplanations(
        lemmas: List<String>, contextMap: Map<String, String> = emptyMap(),
        onProgress: (BatchExplainProgress) -> Unit = {}
    ): Result<Int> = resultOf {
        val keys = normalized(lemmas)
        val contexts = contextMap.mapKeys { it.key.trim().lowercase() }
        var completed = 0
        var generated = 0
        onProgress(BatchExplainProgress(0, keys.size))
        for (batch in keys.chunked(12)) {
            currentCoroutineContext().ensureActive()
            try {
                generated += explainBatch(batch, contexts)
            } catch (e: AiError) {
                onProgress(BatchExplainProgress(completed, keys.size, completed - generated, error = e))
                throw e
            }
            completed += batch.size
            onProgress(BatchExplainProgress(completed, keys.size, completed - generated))
        }
        generated
    }

    private fun WordEntity.readAloudText() = vocabStyleBlurbEn.ifBlank { shortDefEn }.ifBlank { lemma }

    suspend fun speakExample(text: String) {
        val ticket = tts.beginPlayback()
        val settings = prefs.getSettings()
        tts.speak(text, settings.edgeVoice, settings.edgeRate, "example", ticket)
    }

    suspend fun downloadOfflineStudyPack(
        lemmas: List<String>, contextMap: Map<String, String> = emptyMap(),
        includeExplanationAudio: Boolean = true, onProgress: (BatchExplainProgress) -> Unit = {}
    ): Result<Int> = resultOf {
        val keys = normalized(lemmas)
        val definitions = generateBatchExplanations(keys, contextMap, onProgress)
        var readings = 0
        val settings = prefs.getSettings()
        for ((i, lemma) in keys.withIndex()) {
            currentCoroutineContext().ensureActive()
            val word = checkNotNull(db.wordDao().getWord(lemma))
            suspend fun save(text: String, prefix: String) =
                checkNotNull(tts.preCache(text, settings.edgeVoice, settings.edgeRate, prefix)) {
                    "语音下载失败，已缓存的内容可复用"
                }
            db.wordDao().updateWordAudio(lemma, save(lemma, "word_$lemma"))
            onProgress(BatchExplainProgress(i + 1, keys.size, stage = "发音"))
            if (includeExplanationAudio) {
                if (word.shortDefEn.isNotBlank()) save(word.shortDefEn, "short_$lemma")
                if (word.hasAiExplanation) {
                    val path = save(word.readAloudText(), "exp_$lemma")
                    db.wordDao().updateExplanationAudio(lemma, path)
                    readings++
                }
                val example = word.aiSampleSentence.ifBlank { word.sampleSentence }
                if (example.isNotBlank()) save(example, "example")
                onProgress(BatchExplainProgress(readings, keys.size, stage = "朗读"))
            }
        }
        definitions.exceptionOrNull()?.let { error ->
            throw IllegalStateException("可用语音已下载。词解未完成，${error.message}", error)
        }
        keys.size
    }

    suspend fun clearSpeechCache() {
        tts.clearCache()
        db.wordDao().clearAudioPaths()
    }

    suspend fun speakWord(lemma: String) {
        val ticket = tts.beginPlayback()
        val settings = prefs.getSettings()
        val key = lemma.trim().lowercase()
        tts.speak(key, settings.edgeVoice, settings.edgeRate, "word_$key", ticket)?.let {
            db.wordDao().updateWordAudio(key, it)
        }
    }

    suspend fun speakExplanation(word: WordEntity) {
        val ticket = tts.beginPlayback()
        val settings = prefs.getSettings()
        tts.speak(word.readAloudText(), settings.edgeVoice, settings.edgeRate, "exp_${word.lemma}", ticket)?.let {
            db.wordDao().updateExplanationAudio(word.lemma, it)
        }
    }

    suspend fun setWordStatus(lemma: String, status: Int) = setWordStatuses(listOf(lemma), status)

    suspend fun setWordStatuses(lemmas: List<String>, status: Int) {
        require(status in WordStatus.NEW..WordStatus.KNOWN)
        val keys = normalized(lemmas)
        db.withTransaction {
            db.wordDao().insertAllIgnore(keys.map { WordEntity(lemma = it) })
            val now = System.currentTimeMillis()
            keys.chunked(900).forEach { db.wordDao().updateStatuses(it, status, now) }
        }
    }

    suspend fun createGroup(name: String, description: String = ""): Long {
        return db.wordGroupDao().insertGroup(
            WordGroupEntity(name = name.trim(), description = description.trim())
        )
    }

    suspend fun renameGroup(groupId: Long, newName: String, description: String = "") {
        val existing = db.wordGroupDao().getAllGroups().firstOrNull { it.id == groupId } ?: return
        db.wordGroupDao().updateGroup(existing.copy(name = newName.trim(), description = description.trim()))
    }

    suspend fun deleteGroup(groupId: Long) {
        val existing = db.wordGroupDao().getAllGroups().firstOrNull { it.id == groupId } ?: return
        db.wordGroupDao().deleteGroup(existing)
    }

    suspend fun addManualWord(lemma: String, groupId: Long?, name: String): Result<Unit> = resultOf {
        db.withTransaction {
            addWordsToGroup(groupId ?: createGroup(name), listOf(lemma))
        }
    }

    suspend fun addWordsToGroup(groupId: Long, lemmas: List<String>) = db.withTransaction {
        val keys = normalized(lemmas)
        db.wordDao().insertAllIgnore(keys.map { WordEntity(lemma = it, status = WordStatus.LEARNING) })
        db.wordGroupDao().addWordsToGroup(keys.map { GroupWordCrossRef(groupId = groupId, lemma = it) })
        keys.chunked(900).forEach { db.wordDao().promoteNew(it, System.currentTimeMillis()) }
    }

    suspend fun removeWordFromGroup(groupId: Long, lemma: String) {
        db.wordGroupDao().removeWordFromGroup(groupId, lemma.lowercase())
    }

    suspend fun deleteVideo(videoId: Long) = imports.delete(videoId)

    suspend fun updatePlaybackPosition(videoId: Long, posMs: Long) {
        db.videoDao().updatePlaybackPosition(videoId, posMs)
    }

    suspend fun incrementPlayCount(videoId: Long) {
        db.videoDao().incrementPlayCount(videoId)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val payload = db.withTransaction {
            BackupPayload(
                version = 2,
                words = db.wordDao().getAllWords().map { it.copy(wordAudioPath = null, explanationAudioPath = null) },
                groups = db.wordGroupDao().getAllGroups(),
                crossRefs = db.wordGroupDao().getAllCrossRefs()
            )
        }
        backupJson.encodeToString(BackupPayload.serializer(), payload)
    }

    suspend fun importBackupJson(jsonText: String): Result<String> = withContext(Dispatchers.IO) {
        resultOf {
            val payload = backupJson.decodeFromString(BackupPayload.serializer(), jsonText)
            require(payload.version in 1..2) { "不支持的备份版本" }
            val words = payload.words.map {
                require(it.lemma.isNotBlank() && it.status in WordStatus.NEW..WordStatus.KNOWN)
                it.copy(wordAudioPath = tts.validCachePath(it.wordAudioPath),
                    explanationAudioPath = tts.validCachePath(it.explanationAudioPath))
            }
            db.withTransaction {
                val dao = db.wordGroupDao()
                val byName = dao.getAllGroups().associateByTo(mutableMapOf()) { it.name.trim() }
                for (word in words) {
                    val existing = db.wordDao().getWord(word.lemma)
                    if (existing == null || word.updatedAt >= existing.updatedAt) {
                        db.wordDao().upsert(word.copy(
                            wordAudioPath = word.wordAudioPath ?: tts.validCachePath(existing?.wordAudioPath),
                            explanationAudioPath = word.explanationAudioPath ?:
                                existing?.takeIf { it.readAloudText() == word.readAloudText() }
                                    ?.let { tts.validCachePath(it.explanationAudioPath) }
                        ))
                    }
                }
                val ids = mutableMapOf<Long, Long>()
                for (group in payload.groups) {
                    val name = group.name.trim()
                    val target = byName.getOrPut(name) {
                        val newGroup = group.copy(id = 0, name = name)
                        newGroup.copy(id = dao.insertGroup(newGroup))
                    }
                    ids[group.id] = target.id
                }
                dao.addWordsToGroup(payload.crossRefs.map { ref ->
                    ref.copy(groupId = ids[ref.groupId] ?: error("备份包含无效分组引用"))
                })
                "已合并 ${words.size} 个单词与 ${ids.values.distinct().size} 个词单分组"
            }
        }
    }
}
