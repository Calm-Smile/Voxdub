package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VideoProjectEntity::class,
        SpeakerProfileEntity::class,
        SubtitleCueEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class VoxDubDatabase : RoomDatabase() {
    abstract fun dao(): VoxDubDao

    companion object {
        @Volatile
        private var instance: VoxDubDatabase? = null

        fun getInstance(context: Context): VoxDubDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoxDubDatabase::class.java,
                    "voxdub_offline.db",
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
