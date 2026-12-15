package com.boolzzz.osmecho.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class VideoWithStats(
    val id: Long,
    val title: String,
    val sourceUrl: String,
    val sourcePlatform: String,
    val mediaPath: String,
    val isVideo: Boolean,
    val thumbnailPath: String?,
    val durationMs: Long,
    val createdAt: Long,
    val lastPlayedPositionMs: Long,
    val playCount: Int,
    val totalWords: Int,
    val knownWords: Int,
    val learningWords: Int
)

data class VideoWordItem(
    val videoId: Long,
    val lemma: String,
    val frequency: Int,
    val firstContextSentence: String,
    val status: Int,
    val phonetic: String,
    val shortDefEn: String,
    val meaningZh: String,
    val hasAiExplanation: Boolean
)

data class GroupWithCount(
    val id: Long,
    val name: String,
    val description: String,
    val createdAt: Long,
    val wordCount: Int
)

@Dao
interface VideoDao {
    @Query(
        """
        SELECT v.*,
            (SELECT COUNT(*) FROM video_words vw WHERE vw.videoId = v.id) AS totalWords,
            (SELECT COUNT(*) FROM video_words vw INNER JOIN words w ON vw.lemma = w.lemma WHERE vw.videoId = v.id AND w.status = 2) AS knownWords,
            (SELECT COUNT(*) FROM video_words vw INNER JOIN words w ON vw.lemma = w.lemma WHERE vw.videoId = v.id AND w.status = 1) AS learningWords
        FROM videos v
        ORDER BY v.createdAt DESC
        """
    )
    fun observeVideosWithStats(): Flow<List<VideoWithStats>>

    @Query("SELECT * FROM videos WHERE id = :videoId")
    fun observeVideo(videoId: Long): Flow<VideoEntity?>

    @Query("SELECT * FROM videos WHERE id = :videoId")
    suspend fun getVideo(videoId: Long): VideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideo(video: VideoEntity): Long

    @Query("UPDATE videos SET lastPlayedPositionMs = :posMs WHERE id = :videoId")
    suspend fun updatePlaybackPosition(videoId: Long, posMs: Long)

    @Query("UPDATE videos SET playCount = playCount + 1 WHERE id = :videoId")
    suspend fun incrementPlayCount(videoId: Long)

    @Delete
    suspend fun deleteVideo(video: VideoEntity)
}

@Dao
interface SubtitleDao {
    @Query("SELECT * FROM subtitle_lines WHERE videoId = :videoId ORDER BY indexInVideo ASC")
    fun observeSubtitles(videoId: Long): Flow<List<SubtitleLineEntity>>

    @Query("SELECT * FROM subtitle_lines WHERE videoId = :videoId ORDER BY indexInVideo ASC")
    suspend fun getSubtitles(videoId: Long): List<SubtitleLineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(lines: List<SubtitleLineEntity>)

    @Query("UPDATE subtitle_lines SET textZh = :textZh WHERE id = :id")
    suspend fun updateTranslation(id: Long, textZh: String)

    @Query("DELETE FROM subtitle_lines WHERE videoId = :videoId")
    suspend fun deleteForVideo(videoId: Long)
}

@Dao
interface WordDao {
    @Query("SELECT * FROM words")
    fun observeAllWords(): Flow<List<WordEntity>>

    @Query("SELECT * FROM words")
    suspend fun getAllWords(): List<WordEntity>

    @Query("SELECT * FROM words WHERE lemma = :lemma")
    fun observeWord(lemma: String): Flow<WordEntity?>

    @Query("SELECT * FROM words WHERE lemma = :lemma")
    suspend fun getWord(lemma: String): WordEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(word: WordEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(words: List<WordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(word: WordEntity)

    @Query("UPDATE words SET status = :status, updatedAt = :updatedAt WHERE lemma = :lemma")
    suspend fun updateStatus(lemma: String, status: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE words SET wordAudioPath = :path WHERE lemma = :lemma")
    suspend fun updateWordAudio(lemma: String, path: String)

    @Query("UPDATE words SET explanationAudioPath = :path WHERE lemma = :lemma")
    suspend fun updateExplanationAudio(lemma: String, path: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoWords(videoWords: List<VideoWordEntity>)

    @Query("DELETE FROM video_words WHERE videoId = :videoId")
    suspend fun deleteVideoWords(videoId: Long)

    @Query(
        """
        SELECT vw.videoId, vw.lemma, vw.frequency, vw.firstContextSentence,
               COALESCE(w.status, 0) AS status,
               COALESCE(w.phonetic, '') AS phonetic,
               COALESCE(w.shortDefEn, '') AS shortDefEn,
               COALESCE(w.meaningZh, '') AS meaningZh,
               CASE WHEN LENGTH(COALESCE(w.vocabStyleBlurbEn, '')) > 0 OR LENGTH(COALESCE(w.shortDefEn, '')) > 0 THEN 1 ELSE 0 END AS hasAiExplanation
        FROM video_words vw
        LEFT JOIN words w ON vw.lemma = w.lemma
        WHERE vw.videoId = :videoId
        ORDER BY vw.frequency DESC, vw.lemma ASC
        """
    )
    fun observeVideoWords(videoId: Long): Flow<List<VideoWordItem>>
}

@Dao
interface WordGroupDao {
    @Query(
        """
        SELECT g.id, g.name, g.description, g.createdAt,
               (SELECT COUNT(*) FROM group_word_cross_ref c WHERE c.groupId = g.id) AS wordCount
        FROM word_groups g
        ORDER BY g.createdAt ASC
        """
    )
    fun observeGroupsWithCount(): Flow<List<GroupWithCount>>

    @Query("SELECT * FROM word_groups ORDER BY createdAt ASC")
    suspend fun getAllGroups(): List<WordGroupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroup(group: WordGroupEntity): Long

    @Update
    suspend fun updateGroup(group: WordGroupEntity)

    @Delete
    suspend fun deleteGroup(group: WordGroupEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addWordToGroup(ref: GroupWordCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addWordsToGroup(refs: List<GroupWordCrossRef>)

    @Query("DELETE FROM group_word_cross_ref WHERE groupId = :groupId AND lemma = :lemma")
    suspend fun removeWordFromGroup(groupId: Long, lemma: String)

    @Query("SELECT groupId FROM group_word_cross_ref WHERE lemma = :lemma")
    fun observeGroupIdsForWord(lemma: String): Flow<List<Long>>

    @Query("SELECT * FROM group_word_cross_ref")
    suspend fun getAllCrossRefs(): List<GroupWordCrossRef>

    @Query(
        """
        SELECT w.* FROM words w
        INNER JOIN group_word_cross_ref c ON w.lemma = c.lemma
        WHERE c.groupId = :groupId
        ORDER BY c.addedAt DESC
        """
    )
    fun observeWordsInGroup(groupId: Long): Flow<List<WordEntity>>
}
