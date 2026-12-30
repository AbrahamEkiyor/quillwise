package com.quillwise.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY createdAt DESC LIMIT 200")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query(
        "SELECT * FROM history " +
            "WHERE inputText LIKE '%' || :query || '%' OR outputText LIKE '%' || :query || '%' OR tool LIKE '%' || :query || '%' " +
            "ORDER BY createdAt DESC LIMIT 200",
    )
    fun search(query: String): Flow<List<HistoryEntity>>

    @Insert
    suspend fun insert(entity: HistoryEntity)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history")
    suspend fun clearAll()
}
