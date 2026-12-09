package com.reprise.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface OutboxDao {
    @Upsert
    suspend fun put(row: OutboxEntity)

    @Upsert
    suspend fun putAll(rows: List<OutboxEntity>)

    @Query("SELECT * FROM outbox WHERE entity_type = :entityType AND entity_id = :entityId")
    suspend fun get(
        entityType: String,
        entityId: String,
    ): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE entity_type = :entityType AND entity_id = :entityId")
    fun observe(
        entityType: String,
        entityId: String,
    ): Flow<OutboxEntity?>

    @Query("DELETE FROM outbox WHERE entity_type = :entityType AND entity_id = :entityId")
    suspend fun delete(
        entityType: String,
        entityId: String,
    )

    /** Oldest first: the push contract applies mutations in the order the client sent them. */
    @Query("SELECT * FROM outbox ORDER BY queued_at, entity_id")
    suspend fun allOrdered(): List<OutboxEntity>

    @Query("SELECT entity_id FROM outbox WHERE entity_type = :entityType AND waiting_on = :waitingOn")
    fun observeIdsWaitingOn(
        entityType: String,
        waitingOn: String,
    ): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM outbox")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE entity_type = :entityType")
    fun observeCountFor(entityType: String): Flow<Int>
}
