package com.boolzzz.osmecho.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VideoEntity::class,
        SubtitleLineEntity::class,
        WordEntity::class,
        VideoWordEntity::class,
        WordGroupEntity::class,
        GroupWordCrossRef::class
    ],
    version = 2,
    exportSchema = true
)
abstract class OsmechoDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun subtitleDao(): SubtitleDao
    abstract fun wordDao(): WordDao
    abstract fun wordGroupDao(): WordGroupDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE videos ADD COLUMN importStage TEXT NOT NULL DEFAULT 'READY'")
                db.execSQL("ALTER TABLE videos ADD COLUMN importMessage TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE videos ADD COLUMN totalTokenCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE videos ADD COLUMN subtitleSourceUri TEXT")
                db.execSQL("ALTER TABLE words ADD COLUMN partOfSpeech TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE words ADD COLUMN aiSampleSentence TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE video_words ADD COLUMN firstStartMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    UPDATE videos SET totalTokenCount = COALESCE(
                        (SELECT SUM(frequency) FROM video_words WHERE videoId = videos.id), 0)
                """)
                // Index the first cue once to avoid scanning long transcripts per lemma.
                db.execSQL("""
                    CREATE TEMP TABLE first_cues (
                        videoId INTEGER NOT NULL, sentence TEXT NOT NULL, firstMs INTEGER NOT NULL,
                        PRIMARY KEY (videoId, sentence)
                    )
                """)
                db.execSQL("""
                    INSERT INTO first_cues
                    SELECT videoId, TRIM(textEn), MIN(startMs) FROM subtitle_lines GROUP BY videoId, TRIM(textEn)
                """)
                db.execSQL("""
                    UPDATE video_words SET firstStartMs = COALESCE((
                        SELECT firstMs FROM first_cues c
                        WHERE c.videoId = video_words.videoId AND c.sentence = video_words.firstContextSentence
                    ), 0)
                """)
                db.execSQL("DROP TABLE first_cues")
            }
        }

        @Volatile
        private var INSTANCE: OsmechoDatabase? = null

        fun getInstance(context: Context): OsmechoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OsmechoDatabase::class.java,
                    "osmecho.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
        }
    }
}
