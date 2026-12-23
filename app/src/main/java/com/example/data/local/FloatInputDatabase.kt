package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SentHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class FloatInputDatabase : RoomDatabase() {
    abstract fun sentHistoryDao(): SentHistoryDao

    companion object {
        @Volatile
        private var instance: FloatInputDatabase? = null

        fun getInstance(context: Context): FloatInputDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FloatInputDatabase::class.java,
                    "float_input_local.db"
                ).build().also { instance = it }
            }
        }
    }
}
