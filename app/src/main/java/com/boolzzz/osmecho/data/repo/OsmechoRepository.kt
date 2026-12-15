package com.boolzzz.osmecho.data.repo

import android.net.Uri
import com.boolzzz.osmecho.data.db.GroupWithCount
import com.boolzzz.osmecho.data.db.GroupWordCrossRef
import com.boolzzz.osmecho.data.db.OsmechoDatabase
import com.boolzzz.osmecho.data.db.SubtitleLineEntity
import com.boolzzz.osmecho.data.db.VideoEntity
import com.boolzzz.osmecho.data.db.VideoWithStats
import com.boolzzz.osmecho.data.db.VideoWordEntity
import com.boolzzz.osmecho.data.db.VideoWordItem
import com.boolzzz.osmecho.data.db.WordEntity
import com.boolzzz.osmecho.data.db.WordGroupEntity
import com.boolzzz.osmecho.data.db.WordStatus
import com.boolzzz.osmecho.data.prefs.AppPreferences
import com.boolzzz.osmecho.domain.TextAnalyzer
import com.boolzzz.osmecho.network.DownloadedMediaBundle
import com.boolzzz.osmecho.network.EdgeTtsService
import com.boolzzz.osmecho.network.LlmService
import com.boolzzz.osmecho.network.MediaIngestionService
import com.boolzzz.osmecho.network.TranscriptSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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
    val llm: LlmService,
    val tts: EdgeTtsService,
    val ingestion: MediaIngestionService
) {
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    val videosFlow: Flow<List<VideoWithStats>> = db.videoDao().observeVideosWithStats()
    val groupsFlow: Flow<List<GroupWithCount>> = db.wordGroupDao().observeGroupsWithCount()
    val allWordsFlow: Flow<List<WordEntity>> = db.wordDao().observeAllWords()

    fun observeVideo(videoId: Long): Flow<VideoEntity?> = db.videoDao().observeVideo(videoId)
    fun observeSubtitles(videoId: Long): Flow<List<SubtitleLineEntity>> = db.subtitleDao().observeSubtitles(videoId)
    fun observeVideoWords(videoId: Long): Flow<List<VideoWordItem>> = db.wordDao().observeVideoWords(videoId)
    fun observeWord(lemma: String): Flow<WordEntity?> = db.wordDao().observeWord(lemma)
    fun observeWordsInGroup(groupId: Long): Flow<List<WordEntity>> = db.wordGroupDao().observeWordsInGroup(groupId)
    fun observeGroupIdsForWord(lemma: String): Flow<List<Long>> = db.wordGroupDao().observeGroupIdsForWord(lemma)

    suspend fun ensureDefaultGroup() {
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

    suspend fun importFromUrl(
        rawUrlInput: String,
        saveAsVideo: Boolean,
        onProgress: (String) -> Unit
    ): Result<Long> = runCatching {
        val bundle = ingestion.downloadFromUrl(rawUrlInput, saveAsVideo, onProgress).getOrThrow()
        finalizeImportedBundle(bundle, onProgress)
    }

    suspend fun importFromLocal(
        mediaUri: Uri,
        subtitleUri: Uri?,
        onProgress: (String) -> Unit
    ): Result<Long> = runCatching {
        val bundle = ingestion.importLocalMedia(mediaUri, subtitleUri, onProgress).getOrThrow()
        finalizeImportedBundle(bundle, onProgress)
    }

    private suspend fun finalizeImportedBundle(
        bundle: DownloadedMediaBundle,
        onProgress: (String) -> Unit
    ): Long {
        val settings = prefs.getSettings()
        var segments: List<TranscriptSegment> = bundle.subtitles

        // If no subtitles exist, run AI Speech-to-Text
        if (segments.isEmpty() && bundle.audioForAsrFile != null) {
            onProgress("未找到原字幕，正在使用 ${settings.asrProvider.displayName} 转写...")
            val asrRes = llm.transcribeAudio(settings, bundle.audioForAsrFile)
            segments = asrRes.getOrElse { err ->
                onProgress("AI 转写暂未完成（${err.message}），已先保存离线媒体")
                emptyList()
            }
            // Cleanup temporary asr_audio if it was separate from main video
            if (bundle.audioForAsrFile.absolutePath != bundle.mediaFile.absolutePath) {
                runCatching { bundle.audioForAsrFile.delete() }
            }
        }

        // Translate English subtitles to Chinese if missing & enabled & key present
        if (segments.isNotEmpty() && segments.all { it.textZh.isBlank() } &&
            settings.autoTranslateOnImport && settings.currentApiKey().isNotBlank()
        ) {
            onProgress("正在使用 AI 生成中文字幕对照...")
            val zhList = llm.translateSubtitlesBatch(settings, segments.map { it.textEn }).getOrNull()
            if (zhList != null && zhList.size == segments.size) {
                segments = segments.mapIndexed { idx, seg -> seg.copy(textZh = zhList[idx]) }
            }
        }

        onProgress("正在分析视频高频词（LingQ 词形还原）...")
        val videoId = db.videoDao().insertVideo(
            VideoEntity(
                title = bundle.title,
                sourceUrl = bundle.sourceUrl,
                sourcePlatform = bundle.sourcePlatform,
                mediaPath = bundle.mediaFile.absolutePath,
                isVideo = bundle.isVideo,
                thumbnailPath = bundle.thumbnailFile?.absolutePath,
                durationMs = bundle.durationMs
            )
        )

        if (segments.isNotEmpty()) {
            saveSubtitlesAndAnalyzeWords(videoId, segments)
        }
        return videoId
    }

    suspend fun saveSubtitlesAndAnalyzeWords(videoId: Long, segments: List<TranscriptSegment>) {
        val subtitleEntities = segments.mapIndexed { idx, seg ->
            SubtitleLineEntity(
                videoId = videoId,
                indexInVideo = idx,
                startMs = seg.startMs,
                endMs = seg.endMs,
                textEn = seg.textEn,
                textZh = seg.textZh
            )
        }
        db.subtitleDao().deleteForVideo(videoId)
        db.subtitleDao().insertAll(subtitleEntities)

        val analyzed = TextAnalyzer.analyzeSentences(segments.map { it.textEn })
        val wordsToInsert = analyzed.map {
            WordEntity(
                lemma = it.lemma,
                sampleSentence = it.firstContextSentence,
                status = WordStatus.NEW
            )
        }
        db.wordDao().insertAllIgnore(wordsToInsert)

        val videoWords = analyzed.map {
            VideoWordEntity(
                videoId = videoId,
                lemma = it.lemma,
                frequency = it.frequency,
                firstContextSentence = it.firstContextSentence
            )
        }
        db.wordDao().deleteVideoWords(videoId)
        db.wordDao().insertVideoWords(videoWords)
    }

    suspend fun translateVideoSubtitles(videoId: Long): Result<Int> = runCatching {
        val settings = prefs.getSettings()
        val subs = db.subtitleDao().getSubtitles(videoId)
        require(subs.isNotEmpty()) { "该视频暂无英文字幕" }
        val translations = llm.translateSubtitlesBatch(settings, subs.map { it.textEn }).getOrThrow()
        subs.forEachIndexed { idx, line ->
            val zh = translations.getOrNull(idx).orEmpty()
            if (zh.isNotBlank()) {
                db.subtitleDao().updateTranslation(line.id, zh)
            }
        }
        subs.size
    }

    suspend fun transcribeExistingVideo(videoId: Long): Result<Int> = runCatching {
        val video = db.videoDao().getVideo(videoId) ?: throw IllegalStateException("未找到视频")
        val file = File(video.mediaPath)
        require(file.exists()) { "本地媒体文件不存在" }
        val settings = prefs.getSettings()
        val segments = llm.transcribeAudio(settings, file).getOrThrow()
        require(segments.isNotEmpty()) { "未能识别到语音内容" }
        saveSubtitlesAndAnalyzeWords(videoId, segments)
        segments.size
    }

    suspend fun ensureWordExplanation(
        lemma: String,
        contextSentence: String = "",
        forceRegenerate: Boolean = false
    ): Result<WordEntity> = runCatching {
        val normalized = lemma.lowercase().trim()
        val existing = db.wordDao().getWord(normalized)
        if (!forceRegenerate && existing != null && existing.hasAiExplanation) {
            return@runCatching existing
        }

        val settings = prefs.getSettings()
        val dto = llm.generateVocabExplanation(
            settings = settings,
            word = normalized,
            contextSentence = contextSentence.ifBlank { existing?.sampleSentence.orEmpty() }
        ).getOrThrow()

        val updated = (existing ?: WordEntity(lemma = normalized)).copy(
            phonetic = dto.phonetic,
            shortDefEn = dto.shortDefEn,
            vocabStyleBlurbEn = dto.vocabStyleBlurbEn,
            usageNotesEn = dto.usageNotesEn,
            meaningZh = dto.meaningZh,
            sampleSentence = dto.sampleSentence.ifBlank { contextSentence.ifBlank { existing?.sampleSentence.orEmpty() } },
            updatedAt = System.currentTimeMillis()
        )
        db.wordDao().upsert(updated)
        updated
    }

    suspend fun speakWord(lemma: String) {
        val settings = prefs.getSettings()
        val path = tts.speak(
            text = lemma,
            voice = settings.edgeVoice,
            rate = settings.edgeRate,
            cacheKeyPrefix = "word_${lemma.lowercase()}"
        )
        if (path != null) {
            db.wordDao().updateWordAudio(lemma.lowercase(), path)
        }
    }

    suspend fun speakExplanation(word: WordEntity) {
        val settings = prefs.getSettings()
        val textToRead = buildString {
            append(word.lemma)
            append(". ")
            if (word.shortDefEn.isNotBlank()) {
                append(word.shortDefEn)
                append(" ")
            }
            if (word.vocabStyleBlurbEn.isNotBlank()) {
                append(word.vocabStyleBlurbEn)
            }
        }.trim()
        val path = tts.speak(
            text = textToRead,
            voice = settings.edgeVoice,
            rate = settings.edgeRate,
            cacheKeyPrefix = "exp_${word.lemma.lowercase()}"
        )
        if (path != null) {
            db.wordDao().updateExplanationAudio(word.lemma.lowercase(), path)
        }
    }

    suspend fun setWordStatus(lemma: String, status: Int) {
        val normalized = lemma.lowercase().trim()
        db.wordDao().insertIgnore(WordEntity(lemma = normalized, status = status))
        db.wordDao().updateStatus(normalized, status)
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

    suspend fun addWordsToGroup(groupId: Long, lemmas: List<String>) {
        val normalized = lemmas.map { it.lowercase().trim() }.filter { it.isNotBlank() }
        db.wordDao().insertAllIgnore(normalized.map { WordEntity(lemma = it, status = WordStatus.LEARNING) })
        db.wordGroupDao().addWordsToGroup(
            normalized.map { GroupWordCrossRef(groupId = groupId, lemma = it) }
        )
        // Promote NEW words to LEARNING when user adds them to a study list
        for (l in normalized) {
            val w = db.wordDao().getWord(l)
            if (w != null && w.status == WordStatus.NEW) {
                db.wordDao().updateStatus(l, WordStatus.LEARNING)
            }
        }
    }

    suspend fun removeWordFromGroup(groupId: Long, lemma: String) {
        db.wordGroupDao().removeWordFromGroup(groupId, lemma.lowercase())
    }

    suspend fun deleteVideo(videoId: Long) {
        val video = db.videoDao().getVideo(videoId) ?: return
        ingestion.deleteMediaBundle(video.mediaPath)
        db.videoDao().deleteVideo(video)
    }

    suspend fun updatePlaybackPosition(videoId: Long, posMs: Long) {
        db.videoDao().updatePlaybackPosition(videoId, posMs)
    }

    suspend fun incrementPlayCount(videoId: Long) {
        db.videoDao().incrementPlayCount(videoId)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val payload = BackupPayload(
            words = db.wordDao().getAllWords(),
            groups = db.wordGroupDao().getAllGroups(),
            crossRefs = db.wordGroupDao().getAllCrossRefs()
        )
        backupJson.encodeToString(BackupPayload.serializer(), payload)
    }

    suspend fun importBackupJson(jsonText: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = backupJson.decodeFromString(BackupPayload.serializer(), jsonText)
            payload.words.forEach { db.wordDao().upsert(it) }
            val oldToNewGroupId = mutableMapOf<Long, Long>()
            for (g in payload.groups) {
                val newId = db.wordGroupDao().insertGroup(g.copy(id = 0))
                oldToNewGroupId[g.id] = newId
            }
            val refs = payload.crossRefs.mapNotNull { ref ->
                val newGid = oldToNewGroupId[ref.groupId] ?: return@mapNotNull null
                GroupWordCrossRef(groupId = newGid, lemma = ref.lemma, addedAt = ref.addedAt)
            }
            db.wordGroupDao().addWordsToGroup(refs)
            "已恢复 ${payload.words.size} 个单词与 ${payload.groups.size} 个词单分组"
        }
    }
}
