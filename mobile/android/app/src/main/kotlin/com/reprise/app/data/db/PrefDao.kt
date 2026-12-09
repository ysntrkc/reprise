package com.reprise.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PrefDao {
    @Upsert
    suspend fun put(row: PrefEntity)

    @Query("DELETE FROM prefs WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("SELECT value FROM prefs WHERE `key` = :key")
    fun observe(key: String): Flow<String?>
}
