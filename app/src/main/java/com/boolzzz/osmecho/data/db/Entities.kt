package com.boolzzz.osmecho.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

object WordStatus {
    const val NEW = 0
    const val LEARNING = 1
    const val KNOWN = 2

    fun label(status: Int): String = when (status) {
        LEARNING -> "学习中"
        KNOWN -> "已掌握"
        else -> "生词"
    }
}

object ImportStage {
    const val DOWNLOADING = "DOWNLOADING"
    const val SUBTITLES = "SUBTITLES"
    const val TRANSCRIBING = "TRANSCRIBING"
    const val ANALYZING = "ANALYZING"
    const val TRANSLATING = "TRANSLATING"
    const val READY = "READY"
    const val PARTIAL = "PARTIAL"
    const val FAILED = "FAILED"
}

@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sourceUrl: String,
    val sourcePlatform: String, // YouTube, Bilibili, X, Local
    val mediaPath: String,
    val isVideo: Boolean,
    val thumbnailPath: String? = null,
    val durationMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val lastPlayedPositionMs: Long = 0L,
    val playCount: Int = 0,
    @ColumnInfo(defaultValue = "'READY'") val importStage: String = ImportStage.READY,
    @ColumnInfo(defaultValue = "''") val importMessage: String = "",
    @ColumnInfo(defaultValue = "0") val totalTokenCount: Int = 0,
    val subtitleSourceUri: String? = null
)

@Entity(
    tableName = "subtitle_lines",
    foreignKeys = [
        ForeignKey(
            entity = VideoEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("videoId")]
)
data class SubtitleLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: Long,
    val indexInVideo: Int,
    val startMs: Long,
    val endMs: Long,
    val textEn: String,
    val textZh: String = ""
)

@Serializable
@Entity(tableName = "words")
data class WordEntity(
    @PrimaryKey val lemma: String, // lowercase canonical lemma
    val phonetic: String = "",
    val shortDefEn: String = "",
    val vocabStyleBlurbEn: String = "", // Vocabulary.com-style engaging explanation
    val usageNotesEn: String = "",
    val meaningZh: String = "",
    val sampleSentence: String = "",
    val wordAudioPath: String? = null,
    val explanationAudioPath: String? = null,
    val status: Int = WordStatus.NEW,
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "''") val partOfSpeech: String = "",
    @ColumnInfo(defaultValue = "''") val aiSampleSentence: String = ""
) {
    val hasAiExplanation: Boolean
        get() = vocabStyleBlurbEn.isNotBlank() || shortDefEn.isNotBlank()
}

@Entity(
    tableName = "video_words",
    primaryKeys = ["videoId", "lemma"],
    foreignKeys = [
        ForeignKey(
            entity = VideoEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("videoId"), Index("lemma")]
)
data class VideoWordEntity(
    val videoId: Long,
    val lemma: String,
    val frequency: Int,
    val firstContextSentence: String = "",
    @ColumnInfo(defaultValue = "0") val firstStartMs: Long = 0L
)

@Serializable
@Entity(tableName = "word_groups")
data class WordGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "group_word_cross_ref",
    primaryKeys = ["groupId", "lemma"],
    foreignKeys = [
        ForeignKey(
            entity = WordGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("groupId"), Index("lemma")]
)
data class GroupWordCrossRef(
    val groupId: Long,
    val lemma: String,
    val addedAt: Long = System.currentTimeMillis()
)
