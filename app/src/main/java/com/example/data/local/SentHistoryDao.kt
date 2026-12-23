package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SentHistoryDao {

    @Query("SELECT * FROM sent_history ORDER BY isPinned DESC, lastUsedAt DESC")
    fun observeAll(): Flow<List<SentHistoryEntity>>

    @Query("SELECT * FROM sent_history WHERE content = :content LIMIT 1")
    suspend fun findByExactContent(content: String): SentHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SentHistoryEntity): Long

    @Update
    suspend fun update(entity: SentHistoryEntity)

    @Query("UPDATE sent_history SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM sent_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sent_history WHERE isPinned = 0")
    suspend fun deleteUnpinned()
}
