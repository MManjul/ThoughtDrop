package com.thoughtdrop.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

data class VaultCardSecret(
    val cardNumber: String = "",
    val expiry: String = "",
    val cvv: String = "",
    val cardPin: String = "",
    val cardHolder: String = "",
    val notes: String = ""
)

data class VaultPasswordSecret(
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = ""
)

@Entity(tableName = "vault_items")
data class VaultItemEntity(
    @PrimaryKey
    val id: String = System.currentTimeMillis().toString(),
    val itemType: String = "card", // "card" | "password"
    val label: String = "",
    val subtitle: String = "", // card network or username
    val last4: String = "",
    val accentColor: String = "emerald",
    val encryptedData: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
