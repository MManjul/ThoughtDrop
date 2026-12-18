package com.thoughtdrop.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "bill_items")
data class BillItemEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val merchant: String = "Expense",
    val amount: Double = 0.0,
    val currency: String = "INR",
    val category: String = "Other", // Subscriptions, Utilities, Groceries, Dining, Health, Shopping, Travel, Other
    val dateStr: String = "",
    val isRecurring: Boolean = false,
    val billingCycle: String = "none", // none, monthly, yearly, weekly
    val nextDueDate: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
