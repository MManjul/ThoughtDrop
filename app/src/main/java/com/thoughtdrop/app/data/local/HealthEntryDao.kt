package com.thoughtdrop.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.thoughtdrop.app.data.model.HealthEntryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HealthEntryDao {
    @Query("SELECT * FROM health_entries ORDER BY recordedAt DESC")
    fun getAllHealthEntries(): Flow<List<HealthEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHealthEntry(entry: HealthEntryEntity)

    @Query("DELETE FROM health_entries WHERE id = :id")
    suspend fun deleteHealthEntryById(id: String)
}
