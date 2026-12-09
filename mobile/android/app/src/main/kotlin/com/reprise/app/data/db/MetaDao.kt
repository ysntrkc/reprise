package com.reprise.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MetaDao {
    @Upsert
    suspend fun put(row: MetaEntity)

    @Query("SELECT * FROM meta WHERE `key` = :key")
    suspend fun get(key: String): MetaEntity?

    @Query("SELECT * FROM meta WHERE `key` = :key")
    fun observe(key: String): Flow<MetaEntity?>

    @Query("DELETE FROM meta")
    suspend fun clear()
}
