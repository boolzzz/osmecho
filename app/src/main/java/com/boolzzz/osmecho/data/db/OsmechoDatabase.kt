package com.boolzzz.osmecho.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VideoEntity::class,
        SubtitleLineEntity::class,
        WordEntity::class,
        VideoWordEntity::class,
        WordGroupEntity::class,
        GroupWordCrossRef::class
    ],
    version = 1,
    exportSchema = false
)
abstract class OsmechoDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun subtitleDao(): SubtitleDao
    abstract fun wordDao(): WordDao
    abstract fun wordGroupDao(): WordGroupDao

    companion object {
        @Volatile
        private var INSTANCE: OsmechoDatabase? = null

        fun getInstance(context: Context): OsmechoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OsmechoDatabase::class.java,
                    "osmecho.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
