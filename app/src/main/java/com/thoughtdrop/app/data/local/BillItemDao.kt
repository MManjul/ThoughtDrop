package com.thoughtdrop.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.thoughtdrop.app.data.model.BillItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BillItemDao {
    @Query("SELECT * FROM bill_items ORDER BY dateStr DESC, createdAt DESC")
    fun getAllBills(): Flow<List<BillItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBill(bill: BillItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBills(bills: List<BillItemEntity>)

    @Query("DELETE FROM bill_items WHERE id = :id")
    suspend fun deleteBill(id: String)
}
