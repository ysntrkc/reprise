package com.reprise.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MirrorDao {
    @Upsert
    suspend fun upsert(rows: List<MirrorEntity>)

    @Query("SELECT * FROM mirror WHERE entity_type = :entityType AND id = :id")
    suspend fun get(
        entityType: String,
        id: String,
    ): MirrorEntity?

    @Query("DELETE FROM mirror WHERE entity_type = :entityType AND id = :id")
    suspend fun delete(
        entityType: String,
        id: String,
    )

    /** Live rows of one type, newest first. A row with `deleted_at` set is a tombstone, not data. */
    @Query(
        "SELECT * FROM mirror WHERE entity_type = :entityType AND deleted_at IS NULL " +
            "ORDER BY updated_at DESC, id",
    )
    fun observe(entityType: String): Flow<List<MirrorEntity>>

    @Query("SELECT * FROM mirror WHERE entity_type = :entityType")
    fun observeIncludingDeleted(entityType: String): Flow<List<MirrorEntity>>
}
