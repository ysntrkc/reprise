package com.reprise.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ConflictDao {
    @Upsert
    suspend fun put(row: ConflictEntity)

    @Query("SELECT * FROM conflicts WHERE entity_type = :entityType AND entity_id = :entityId")
    suspend fun get(
        entityType: String,
        entityId: String,
    ): ConflictEntity?

    @Query("DELETE FROM conflicts WHERE entity_type = :entityType AND entity_id = :entityId")
    suspend fun delete(
        entityType: String,
        entityId: String,
    )

    @Query("SELECT * FROM conflicts ORDER BY raised_at, entity_id")
    fun observe(): Flow<List<ConflictEntity>>

    @Query("SELECT COUNT(*) FROM conflicts")
    suspend fun count(): Int

    @Query("DELETE FROM conflicts")
    suspend fun clear()
}

@Dao
interface DeadLetterDao {
    @Insert
    suspend fun insert(row: DeadLetterEntity)

    @Query("SELECT * FROM dead_letters ORDER BY raised_at, id")
    fun observe(): Flow<List<DeadLetterEntity>>

    @Query("SELECT * FROM dead_letters ORDER BY raised_at, id")
    suspend fun all(): List<DeadLetterEntity>

    @Query("SELECT COUNT(*) FROM dead_letters")
    fun observeCount(): Flow<Int>

    @Query("DELETE FROM dead_letters WHERE id = :id")
    suspend fun delete(id: Long)
}
